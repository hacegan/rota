package dev.rota.bff;

import dev.rota.application.GetRoster;
import dev.rota.application.RequestContext;
import dev.rota.application.Roster;
import dev.rota.application.RosterPlan;
import dev.rota.application.RosterRepository;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P27: virtual-thread fan-out is correct, parallel, context-carrying and bounded. */
class RosterFanOutTest {

    @Test
    void resultsKeepTheRequestOrderAndMissingIdsAreNull() {
        Store store = new Store(Duration.ZERO);
        RosterFanOut fanOut = new RosterFanOut(new GetRoster(store), Duration.ofSeconds(5));

        List<Roster> rosters = fanOut.fetch(List.of("r3", "missing", "r1", "r2"));

        assertEquals("r3", rosters.get(0).id());
        assertNull(rosters.get(1));
        assertEquals("r1", rosters.get(2).id());
        assertEquals("r2", rosters.get(3).id());
    }

    @Test
    void readsRunInParallelOnVirtualThreadsWithTheRequestContext() {
        Store store = new Store(Duration.ofMillis(300));
        RosterFanOut fanOut = new RosterFanOut(new GetRoster(store), Duration.ofSeconds(5));
        List<String> ids = IntStream.rangeClosed(1, 20).mapToObj(i -> "r" + i).toList();

        long start = System.nanoTime();
        List<Roster> rosters = RequestContext.callWith(new RequestContext("corr-fanout-1"), () -> fanOut.fetch(ids));
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertEquals(20, rosters.size());
        assertTrue(millis < 300L * 20 / 3, "20 reads of 300 ms took " + millis + " ms: not parallel");
        assertEquals(Set.of(true), Set.copyOf(store.virtual.values()), "every read ran on a virtual thread");
        assertEquals(Set.of("corr-fanout-1"), Set.copyOf(store.context.values()), "context re-bound in every task");
        assertTrue(store.maxConcurrent.get() > 1, "reads overlapped");
    }

    @Test
    void tooManyIdsAndTimeoutsAreBoundedFailures() {
        Store slow = new Store(Duration.ofSeconds(10));
        RosterFanOut fanOut = new RosterFanOut(new GetRoster(slow), Duration.ofMillis(200));

        assertThrows(RosterFanOut.FanOutLimitException.class,
                () -> fanOut.fetch(IntStream.rangeClosed(1, RosterFanOut.MAX_IDS + 1).mapToObj(i -> "r" + i).toList()));
        long start = System.nanoTime();
        assertThrows(RosterFanOut.FanOutLimitException.class, () -> fanOut.fetch(List.of("r1", "r2")));
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 5_000, "timeout cancels the slow reads");
    }

    @Test
    void repeatedFanOutDoesNotGrowPlatformThreads() {
        Store store = new Store(Duration.ofMillis(5));
        RosterFanOut fanOut = new RosterFanOut(new GetRoster(store), Duration.ofSeconds(5));
        List<String> ids = IntStream.rangeClosed(1, 10).mapToObj(i -> "r" + i).toList();
        fanOut.fetch(ids); // warm-up: lets the virtual-thread carrier pool start
        int before = ManagementFactory.getThreadMXBean().getThreadCount();

        for (int i = 0; i < 200; i++) {
            assertEquals(10, fanOut.fetch(ids).size());
        }

        int after = ManagementFactory.getThreadMXBean().getThreadCount();
        assertTrue(after - before <= Runtime.getRuntime().availableProcessors() + 2,
                "platform threads grew from " + before + " to " + after + " over 2000 virtual reads");
    }

    /** In-memory store that records the thread kind and request context of each read. */
    private static final class Store implements RosterRepository {

        final Map<String, Boolean> virtual = new ConcurrentHashMap<>();
        final Map<String, String> context = new ConcurrentHashMap<>();
        final AtomicInteger concurrent = new AtomicInteger();
        final AtomicInteger maxConcurrent = new AtomicInteger();
        private final Duration latency;

        Store(Duration latency) {
            this.latency = latency;
        }

        @Override
        public String nextId() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void save(Roster roster) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Roster> findById(String id) {
            int now = concurrent.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            try {
                virtual.put(id, Thread.currentThread().isVirtual());
                context.put(id, RequestContext.current().map(RequestContext::correlationId).orElse("unbound"));
                if (!latency.isZero()) {
                    new CountDownLatch(1).await(latency.toMillis(), TimeUnit.MILLISECONDS);
                }
                if (id.equals("missing")) {
                    return Optional.empty();
                }
                return Optional.of(new Roster(id, "mini", Roster.Operation.SOLVE, ZoneId.of("Europe/Istanbul"),
                        new RosterPlan(new RosterPlan.ScoreSummary(0, 0, 0), List.of(), List.of(), List.of(), new ArrayList<>())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } finally {
                concurrent.decrementAndGet();
            }
        }
    }
}
