package dev.rota.messaging;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P11: rota.outbox.relay selects the publisher; cdc builds the poller disabled. No Docker needed. */
class OutboxRelayModeTest {

    @Test
    void parsesPollingAndCdcCaseInsensitively() {
        assertEquals(OutboxRelayMode.POLLING, OutboxRelayMode.parse("polling"));
        assertEquals(OutboxRelayMode.CDC, OutboxRelayMode.parse("CDC"));
        assertEquals(OutboxRelayMode.CDC, OutboxRelayMode.parse(" cdc "));
    }

    @Test
    void blankMeansPollingTheP10Default() {
        assertEquals(OutboxRelayMode.POLLING, OutboxRelayMode.parse(null));
        assertEquals(OutboxRelayMode.POLLING, OutboxRelayMode.parse(""));
    }

    @Test
    void unknownValueFailsFast() {
        assertThrows(IllegalArgumentException.class, () -> OutboxRelayMode.parse("debezium"));
    }

    @Test
    void cdcBuildsThePollerDisabledAndPollingKeepsIt() {
        // Nothing here opens a connection: the relay only stores its collaborators.
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        OutboxRelay relay = new OutboxRelay(dataSource, new DataSourceTransactionManager(dataSource), record -> { }, 10);
        MessagingConfiguration configuration = new MessagingConfiguration();

        OutboxPollingLoop cdc = configuration.outboxPollingLoop(relay, "PT1S", true, "cdc");
        OutboxPollingLoop polling = configuration.outboxPollingLoop(relay, "PT1S", true, "polling");

        assertFalse(cdc.enabled(), "cdc: Debezium publishes, the poller must stay off");
        assertTrue(polling.enabled(), "polling: P10 behaviour");
    }
}
