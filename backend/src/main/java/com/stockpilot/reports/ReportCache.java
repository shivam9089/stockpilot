package com.stockpilot.reports;

import com.stockpilot.common.error.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Report results cached in Redis, with three defences that the k6 load test showed were all
 * needed (docs/PERFORMANCE.md, "Load test"):
 *
 * <ol>
 * <li><b>Generations, batched.</b> Each entry stores the generation of its scope
 * ({@code rpt:gen:<org>:<store>}) it was computed at; an entry from an older generation is stale.
 * A stock change only marks the store dirty (SADD), and {@link #flush} bumps the generations of
 * dirty stores every {@code app.reports.evict-interval}, so a busy store's reports go stale at most
 * once per interval instead of on every sale. No SCAN/KEYS; SPOP is atomic across instances.</li>
 * <li><b>Stale-while-revalidate.</b> When an entry is stale, the one request that wins a short
 * Redis lock recomputes it; everyone else gets the previous result at once ({@code X-Cache: STALE}).
 * Without this, every dashboard request in flight recomputed together after each eviction.</li>
 * <li><b>Bulkhead.</b> At most {@code app.reports.max-concurrent} reports are computed at the same
 * time per instance, so reports can never take the whole connection pool away from checkouts.
 * A request that can't start within {@code app.reports.queue-timeout} gets 503 REPORTS_BUSY.</li>
 * </ol>
 * If Redis is down the report is computed every time (still through the bulkhead) and says MISS.
 */
@Component
public class ReportCache {

    private static final Logger log = LoggerFactory.getLogger(ReportCache.class);
    private static final String DIRTY = "rpt:dirty";
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);

    public enum Result { HIT, MISS, STALE }

    /** A result and where it came from, for the X-Cache response header. */
    public record Cached<T>(T value, Result result) {
        public String header() {
            return result.name();
        }
    }

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Duration ttl;
    private final boolean enabled;
    private final Semaphore bulkhead;
    private final Duration queueTimeout;
    private final AtomicBoolean warned = new AtomicBoolean();
    private final Map<Result, Counter> results;
    private final Timer computeTimer;

    public ReportCache(StringRedisTemplate redis, ObjectMapper json, MeterRegistry meters,
            @Value("${app.reports.cache-ttl:10m}") Duration ttl,
            @Value("${app.reports.cache-enabled:true}") boolean enabled,
            @Value("${app.reports.max-concurrent:3}") int maxConcurrent,
            @Value("${app.reports.queue-timeout:10s}") Duration queueTimeout) {
        this.redis = redis;
        this.json = json;
        this.ttl = ttl;
        this.enabled = enabled;
        this.bulkhead = new Semaphore(maxConcurrent, true);
        this.queueTimeout = queueTimeout;
        this.results = Map.of(
                Result.HIT, meters.counter("stockpilot.reports.cache", "result", "hit"),
                Result.MISS, meters.counter("stockpilot.reports.cache", "result", "miss"),
                Result.STALE, meters.counter("stockpilot.reports.cache", "result", "stale"));
        this.computeTimer = Timer.builder("stockpilot.reports.compute").description("Time to compute a report (cache miss)")
                .publishPercentileHistogram().register(meters);
    }

    /** Store scope 0 = organization-wide reports. */
    public static String genKey(long orgId, long storeId) {
        return "rpt:gen:" + orgId + ":" + storeId;
    }

    public <T> Cached<T> get(long orgId, long storeId, String report, String params, Class<T> type, Supplier<T> compute) {
        if (!enabled) return counted(new Cached<>(computeBounded(compute), Result.MISS));
        String key = "rpt:" + orgId + ":" + storeId + ":" + report + ":" + params;
        String gen;
        String raw;
        try {
            gen = redis.opsForValue().get(genKey(orgId, storeId));
            if (gen == null) gen = "0";
            raw = redis.opsForValue().get(key);
            warned.set(false);
        } catch (RuntimeException e) {
            if (warned.compareAndSet(false, true)) log.warn("Report cache unavailable, computing reports directly ({})", e.getMessage());
            return counted(new Cached<>(computeBounded(compute), Result.MISS));
        }

        if (raw != null) {
            int nl = raw.indexOf('\n');
            T cached = json.readValue(raw.substring(nl + 1), type);
            if (raw.substring(0, nl).equals(gen)) return counted(new Cached<>(cached, Result.HIT));
            if (!tryLock(key)) return counted(new Cached<>(cached, Result.STALE)); // someone else is refreshing it
            try {
                return counted(new Cached<>(computeAndStore(key, gen, compute), Result.MISS));
            } finally {
                unlock(key);
            }
        }
        return counted(new Cached<>(computeAndStore(key, gen, compute), Result.MISS));
    }

    /**
     * Stored with the generation read <i>before</i> computing: if the stock changes meanwhile, the
     * entry is already stale when it lands, rather than wrongly fresh.
     */
    private <T> T computeAndStore(String key, String gen, Supplier<T> compute) {
        T value = computeBounded(compute);
        try {
            redis.opsForValue().set(key, gen + "\n" + json.writeValueAsString(value), ttl);
        } catch (RuntimeException e) {
            log.debug("Could not cache report {}: {}", key, e.getMessage());
        }
        return value;
    }

    private <T> T computeBounded(Supplier<T> compute) {
        boolean acquired;
        try {
            acquired = bulkhead.tryAcquire(queueTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        if (!acquired) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REPORTS_BUSY",
                    "Reports are busy right now. Try again in a few seconds", Map.of("Retry-After", "5"));
        }
        try {
            return computeTimer.record(compute);
        } finally {
            bulkhead.release();
        }
    }

    private boolean tryLock(String key) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("rpt:lock:" + key, "1", LOCK_TTL));
        } catch (RuntimeException e) {
            return true; // no Redis: just compute
        }
    }

    private void unlock(String key) {
        try {
            redis.delete("rpt:lock:" + key);
        } catch (RuntimeException e) {
            log.debug("Could not release report lock {} (expires in {}): {}", key, LOCK_TTL, e.getMessage());
        }
    }

    private <T> Cached<T> counted(Cached<T> c) {
        results.get(c.result()).increment();
        return c;
    }

    /** Called when a store's stock or sales change: that store's reports and the org-wide ones go stale. */
    public void evict(long orgId, long storeId) {
        try {
            redis.opsForSet().add(DIRTY, orgId + ":" + storeId);
        } catch (RuntimeException e) {
            log.warn("Could not evict reports of store {} ({}); they expire within {}", storeId, e.getMessage(), ttl);
        }
    }

    /** Makes stale the reports of every store marked dirty since the last flush (and their org-wide ones). */
    @Scheduled(fixedDelayString = "${app.reports.evict-interval:2s}")
    public void flush() {
        try {
            Set<Long> orgs = new HashSet<>();
            for (String member; (member = redis.opsForSet().pop(DIRTY)) != null; ) {
                String[] p = member.split(":");
                redis.opsForValue().increment(genKey(Long.parseLong(p[0]), Long.parseLong(p[1])));
                orgs.add(Long.parseLong(p[0]));
            }
            for (long org : orgs) redis.opsForValue().increment(genKey(org, 0));
        } catch (RuntimeException e) {
            log.debug("Report cache flush skipped: {}", e.getMessage());
        }
    }
}
