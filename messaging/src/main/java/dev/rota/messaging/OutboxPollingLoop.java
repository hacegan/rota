package dev.rota.messaging;

import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs the {@link OutboxRelay} on one background thread: every {@code interval} it drains full
 * batches until a batch is short or fails. Started and stopped with the Spring context. Disabled
 * ({@code rota.outbox.polling-enabled=false}) it does nothing, so tests can drive the relay.
 */
public final class OutboxPollingLoop implements SmartLifecycle {

    private static final System.Logger LOG = System.getLogger(OutboxPollingLoop.class.getName());

    private final OutboxRelay relay;
    private final Duration interval;
    private final boolean enabled;
    private ScheduledExecutorService executor;
    private volatile boolean running;

    public OutboxPollingLoop(OutboxRelay relay, Duration interval, boolean enabled) {
        this.relay = Objects.requireNonNull(relay, "relay");
        this.interval = Objects.requireNonNull(interval, "interval");
        this.enabled = enabled;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        if (enabled) {
            executor = Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "rota-outbox-relay");
                thread.setDaemon(true);
                return thread;
            });
            long millis = Math.max(1, interval.toMillis());
            executor.scheduleWithFixedDelay(this::drain, millis, millis, TimeUnit.MILLISECONDS);
        }
        running = true;
    }

    /** Publishes full batches back to back; stops at a short or failed batch until the next tick. */
    void drain() {
        try {
            OutboxRelay.BatchResult result;
            do {
                result = relay.publishBatch();
            } while (result.failed() == 0 && result.published() == relay.batchSize());
        } catch (RuntimeException e) {
            // e.g. database briefly unavailable: rows stay unpublished, next tick retries
            LOG.log(System.Logger.Level.WARNING, "outbox relay tick failed: {0}", e.toString());
        }
    }

    @Override
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            executor = null;
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public boolean enabled() {
        return enabled;
    }
}
