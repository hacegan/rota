package dev.rota.projection;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Optional;

/**
 * Redis cache for read-roster JSON (key {@code rota:read-roster:<id>}, value = the API JSON, TTL).
 * The cache is an optimisation only: a Redis error is logged and treated as a miss / no-op, so
 * reads fall back to PostgreSQL and event processing never fails because of Redis.
 */
public class ReadRosterCache {

    static final String KEY_PREFIX = "rota:read-roster:";

    private static final System.Logger LOG = System.getLogger(ReadRosterCache.class.getName());

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public ReadRosterCache(StringRedisTemplate redis, Duration ttl) {
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("rota.projection.cache-ttl must be positive, was " + ttl);
        }
        this.redis = redis;
        this.ttl = ttl;
    }

    public static String key(String rosterId) {
        return KEY_PREFIX + rosterId;
    }

    public Optional<String> get(String rosterId) {
        try {
            return Optional.ofNullable(redis.opsForValue().get(key(rosterId)));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Redis get failed, reading from PostgreSQL: " + e.getMessage());
            return Optional.empty();
        }
    }

    public void put(String rosterId, String json) {
        try {
            redis.opsForValue().set(key(rosterId), json, ttl);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Redis set failed, not cached: " + e.getMessage());
        }
    }

    public void evict(String rosterId) {
        try {
            redis.delete(key(rosterId));
        } catch (RuntimeException e) {
            // shortcut: a failed evict leaves stale JSON until the TTL expires; add a retry if that matters
            LOG.log(System.Logger.Level.WARNING, "Redis evict failed, stale until TTL: " + e.getMessage());
        }
    }
}
