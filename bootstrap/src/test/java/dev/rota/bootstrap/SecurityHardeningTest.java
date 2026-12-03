package dev.rota.bootstrap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P18 hardening in the default profile: security headers, request size limit, query-parameter and
 * path validation (ApiHardeningFilter), and no internals in error bodies (ApiExceptionHandler).
 * MockMvc only runs filters it is given, so the filter bean is added explicitly.
 */
@SpringBootTest
class SecurityHardeningTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ApiHardeningFilter hardeningFilter;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).addFilters(hardeningFilter).build();
    }

    @Test
    void securityHeadersOnApiResponses() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void oversizedBodyIsRefused() throws Exception {
        mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini")
                        .contentType("application/json").content(new byte[(int) ApiHardeningFilter.MAX_BODY_BYTES + 1]))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error").value("payload_too_large"));
    }

    @Test
    void invalidQueryParametersAreRefusedWithoutEcho() throws Exception {
        mockMvc.perform(get("/api/health").param("x", "a".repeat(ApiHardeningFilter.MAX_PARAM_LENGTH + 1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"));
        mockMvc.perform(get("/api/health").param("q", "line\nbreak"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"))
                .andExpect(content().string(not(containsString("line"))));
        mockMvc.perform(get("/api/health").param("employeeId", "E1' OR '1'='1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"));
        mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini").param("fixture", "tight"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"));
    }

    @Test
    void fixtureKeepsItsAllowListError() throws Exception {
        // path-like values pass the generic bounds and are refused by the fixture allow-list, as before
        mockMvc.perform(post("/api/rosters/solve").param("fixture", "../fixtures/mini"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_fixture"));
    }

    @Test
    void invalidPathSegmentIsRefused() throws Exception {
        mockMvc.perform(get("/api/rosters/" + "x".repeat(65)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"));
    }

    @Test
    void unexpectedExceptionHasNoInternals() {
        ResponseEntity<ErrorResponse> response = new ApiExceptionHandler()
                .unexpected(new IllegalStateException("db password=secret at dev.rota.Internal"));
        assertEquals(500, response.getStatusCode().value());
        ErrorResponse body = response.getBody();
        assertEquals("internal_error", body.error());
        assertFalse(body.message().contains("secret") || body.message().contains("dev.rota"), body.message());
    }
}
