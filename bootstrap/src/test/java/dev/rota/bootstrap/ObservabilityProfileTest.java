package dev.rota.bootstrap;

import dev.rota.application.SchedulingPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P16, profile {@code obs} without the obs stack: /actuator/prometheus is exposed and carries the
 * custom solver meters. Traces and Loki lines go nowhere here (exporters only log warnings); the
 * live path is checked by verify_p16's smoke run.
 */
@SpringBootTest
@ActiveProfiles("obs")
class ObservabilityProfileTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private SchedulingPort schedulingPort;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void solverIsMetered() {
        assertInstanceOf(MeteredSchedulingPort.class, schedulingPort);
    }

    @Test
    void prometheusEndpointShowsSolveMeters() throws Exception {
        mockMvc.perform(post("/api/rosters/solve").param("fixture", "mini"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("rota_solve_duration_seconds_count")))
                .andExpect(content().string(containsString("rota_solve_duration_seconds_bucket{")))
                .andExpect(content().string(containsString("le=\"35.0\"")))
                .andExpect(content().string(containsString("rota_roster_unassigned_seats{")))
                .andExpect(content().string(containsString("operation=\"solve\"")));
    }

    @Test
    void healthEndpointIsExposed() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("UP")));
    }
}
