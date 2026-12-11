package dev.rota.gateway;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;

/**
 * Fixed-window rate limit with the counters in Redis (P27): one INCR per request on
 * {@code rota:gw:rl:<client>:<window>}, the key expires with its window. Counters are shared by every
 * gateway instance that uses the same Redis.
 * <p>
 * If Redis is unreachable the limiter FAILS OPEN (requests pass, response header
 * X-RateLimit-Status: degraded): the API keeps working and the outage is visible. This is a deliberate
 * availability choice for a local edge; flip {@code failOpen} to deny instead.
 * shortcut: fixed window (a burst of 2x limit is possible at a window edge); use a sliding window or token
 * bucket script if that ever matters.
 */
public final class RedisRateLimiter {

    public record Decision(boolean allowed, long limit, long remaining, long retryAfterSeconds, boolean degraded) {
    }

    private final StringRedisTemplate redis;
    private final long limit;
    private final Duration window;
    private final boolean failOpen;
    private final Clock clock;

    public RedisRateLimiter(StringRedisTemplate redis, long limit, Duration window, boolean failOpen, Clock clock) {
        if (limit < 1 || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("rate limit needs limit >= 1 and a positive window");
        }
        this.redis = redis;
        this.limit = limit;
        this.window = window;
        this.failOpen = failOpen;
        this.clock = clock;
    }

    public Decision check(String client) {
        long windowMillis = window.toMillis();
        long now = clock.millis();
        long slot = now / windowMillis;
        long retryAfter = Math.max(1, ((slot + 1) * windowMillis - now + 999) / 1000);
        String key = "rota:gw:rl:" + client + ":" + slot;
        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redis.expire(key, window.plusSeconds(1));
            }
            long used = count == null ? 0 : count;
            return new Decision(used <= limit, limit, Math.max(0, limit - used), retryAfter, false);
        } catch (RuntimeException redisDown) {
            return new Decision(failOpen, limit, failOpen ? limit : 0, retryAfter, true);
        }
    }
}
