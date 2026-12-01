package dev.rota.projection;

import java.util.Optional;

/**
 * CQRS read side: projects events into read_roster and serves it cache-aside through Redis.
 */
public class ReadRosters {

    static final String ROSTER_REPAIRED = "RosterRepaired";

    private final ReadRosterStore store;
    private final ReadRosterCache cache;

    public ReadRosters(ReadRosterStore store, ReadRosterCache cache) {
        this.store = store;
        this.cache = cache;
    }

    /** Cache-aside: Redis first; on a miss read PostgreSQL and cache the JSON. Misses are not cached. */
    public Optional<String> find(String rosterId) {
        Optional<String> cached = cache.get(rosterId);
        if (cached.isPresent()) {
            return cached;
        }
        Optional<String> json = store.findJson(rosterId);
        // shortcut: a read racing a repair commit can re-cache the old JSON until the TTL; use versioned keys if that matters
        json.ifPresent(value -> cache.put(rosterId, value));
        return json;
    }

    /**
     * Applies one event. A duplicate (event id already processed) changes nothing. A RosterRepaired
     * evicts the roster's cache entry after the transaction committed, so the next read sees it.
     */
    public void onEvent(String eventId, String eventType, String payload) {
        store.apply(eventId, eventType, payload)
                .filter(event -> ROSTER_REPAIRED.equals(event.eventType()))
                .ifPresent(event -> cache.evict(event.aggregateId()));
    }
}
