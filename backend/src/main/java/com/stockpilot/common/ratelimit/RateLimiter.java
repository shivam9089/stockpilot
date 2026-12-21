package com.stockpilot.common.ratelimit;

import com.stockpilot.common.error.ApiException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Fixed-window counter. Redis (shared by every API instance) with an in-memory fallback
 * so a Redis outage degrades to per-instance limits instead of blocking logins.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    // INCR + set the expiry on first hit, atomically. Returns {count, ttl-ms}.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final RedisScript<List> SCRIPT = RedisScript.of("""
            local c = redis.call('INCR', KEYS[1])
            if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return {c, redis.call('PTTL', KEYS[1])}
            """, List.class);

    private record Window(long resetAt, int count) {}

    private final StringRedisTemplate redis;
    private final Map<String, Window> memory = new ConcurrentHashMap<>();
    private final AtomicBoolean warned = new AtomicBoolean();

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** @throws ApiException 429 RATE_LIMITED with Retry-After when the key is over its limit. */
    public void check(String key, int limit, Duration window) {
        long[] result = redis != null ? viaRedis(key, window) : null;
        if (result == null) result = viaMemory(key, window);
        if (result[0] > limit) {
            long retryAfter = Math.max(1, (result[1] + 999) / 1000);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many attempts. Try again in " + retryAfter + "s",
                    Map.of("Retry-After", String.valueOf(retryAfter)));
        }
    }

    @SuppressWarnings("unchecked")
    private long[] viaRedis(String key, Duration window) {
        try {
            List<Long> r = redis.execute(SCRIPT, List.of("rl:" + key), String.valueOf(window.toMillis()));
            warned.set(false);
            return new long[] {r.get(0), r.get(1)};
        } catch (RuntimeException e) {
            if (warned.compareAndSet(false, true)) log.warn("Rate limiter: Redis unavailable, using memory ({})", e.getMessage());
            return null;
        }
    }

    private long[] viaMemory(String key, Duration window) {
        long now = System.currentTimeMillis();
        Window w = memory.compute(key, (k, old) -> old == null || old.resetAt() <= now
                ? new Window(now + window.toMillis(), 1)
                : new Window(old.resetAt(), old.count() + 1));
        if (memory.size() > 10_000) memory.entrySet().removeIf(e -> e.getValue().resetAt() <= now);
        return new long[] {w.count(), w.resetAt() - now};
    }
}
