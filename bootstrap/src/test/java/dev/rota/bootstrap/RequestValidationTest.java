package dev.rota.bootstrap;

import dev.rota.application.RosterPlan;
import dev.rota.application.SchedulingPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P28: Bean Validation at the REST boundary (rota.yaml). An invalid parameter is 400 with the one error body
 * {@code {"error":"invalid_parameter","message":"<name>: <rule>"}} (fixed English rule text) and never reaches the solver: the
 * SchedulingPort is replaced by a Mockito mock and must see no call at all.
 *
 * <p>MockMvc is built without the servlet filters, so these requests reach Spring MVC's validation directly
 * instead of being stopped earlier by ApiHardeningFilter (SecurityHardeningTest covers the filter).
 */
@SpringBootTest
class RequestValidationTest {

    private static final RosterPlan EMPTY_PLAN = new RosterPlan(new RosterPlan.ScoreSummary(0, 0, 0),
            List.of(), List.of(), List.of(), List.of());

    @Autowired
    private WebApplicationContext context;

    @MockitoBean
    private SchedulingPort scheduling;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void blankFixtureIsInvalidAndNeverReachesTheSolver() throws Exception {
        for (String endpoint : List.of("/api/rosters/solve", "/api/rosters/repair")) {
            mockMvc.perform(post(endpoint).param("fixture", " "))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("invalid_parameter"))
                    .andExpect(jsonPath("$.message").value("fixture: must not be blank"));
        }
        verifyNoInteractions(scheduling);
    }

    @Test
    void overlongFixtureIsInvalidWithoutEchoAndNeverReachesTheSolver() throws Exception {
        String overlong = "fixture-name-" + "z".repeat(RequestConstraints.FIXTURE_MAX);
        for (String endpoint : List.of("/api/rosters/solve", "/api/rosters/repair")) {
            mockMvc.perform(post(endpoint).param("fixture", overlong))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("invalid_parameter"))
                    .andExpect(jsonPath("$.message").value("fixture: is too long"))
                    .andExpect(content().string(not(containsString(overlong))));
        }
        verifyNoInteractions(scheduling);
    }

    @Test
    void malformedRosterIdIsInvalid() throws Exception {
        mockMvc.perform(get("/api/rosters/" + "x".repeat(65)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_parameter"))
                .andExpect(jsonPath("$.message").value("id: has an invalid format"));
        verifyNoInteractions(scheduling);
    }

    @Test
    void wellFormedUnknownFixtureKeepsItsAllowListError() throws Exception {
        // Validation checks the shape only; which fixtures an endpoint accepts stays the use case's rule.
        mockMvc.perform(post("/api/rosters/solve").param("fixture", "sick"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_fixture"));
        mockMvc.perform(post("/api/rosters/solve").param("fixture", "../fixtures/mini"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("unknown_fixture"));
        verifyNoInteractions(scheduling);
    }

    @Test
    void validFixtureReachesTheMockedSolver() throws Exception {
        // Positive control: the mock above really is the solver the use cases call.
        when(scheduling.solve(any())).thenReturn(EMPTY_PLAN);

        mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fixture").value("mini"));

        verify(scheduling).solve(any());
    }
}
