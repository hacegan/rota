package dev.rota.bootstrap;

import dev.rota.application.SchedulingPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P17, profile {@code obs2} without the stacks: it pulls in profile {@code obs} (group) and sends
 * traces and the loki4j push to the OpenTelemetry Collector (127.0.0.1:4328 / :3500). The live path
 * is checked by verify_p17's smoke run. Assumes OTLP_TRACES_URL / LOKI_URL are not set in the test
 * JVM's environment (they would win over the profile file by design).
 */
@SpringBootTest
@ActiveProfiles("obs2")
class ObservabilityObs2ProfileTest {

    @Autowired
    private Environment environment;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private SchedulingPort schedulingPort;

    @Test
    void obs2IncludesObs() {
        assertTrue(List.of(environment.getActiveProfiles()).contains("obs"),
                () -> "active: " + List.of(environment.getActiveProfiles()));
        assertInstanceOf(MeteredSchedulingPort.class, schedulingPort);
    }

    @Test
    void exportsGoToTheCollector() {
        assertEquals("http://127.0.0.1:4328/v1/traces", environment.getProperty("rota.obs.otlp-traces-url"));
        assertEquals("http://127.0.0.1:4328/v1/traces", environment.getProperty("management.otlp.tracing.endpoint"));
        assertEquals("http://127.0.0.1:3500/loki/api/v1/push", environment.getProperty("rota.obs.loki-url"));
    }

    @Test
    void prometheusEndpointStillServed() throws Exception {
        MockMvcBuilders.webAppContextSetup(context).build()
                .perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("rota_roster_unassigned_seats")));
    }
}
