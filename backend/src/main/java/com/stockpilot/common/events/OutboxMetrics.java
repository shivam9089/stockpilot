package com.stockpilot.common.events;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Outbox health for Prometheus: how many events wait to be published and how old the oldest is.
 * Lag that keeps growing = Kafka is down or the publisher is stuck. Sampled every few seconds
 * (one query on the partial index of unpublished rows) rather than queried on every scrape.
 */
@Component
public class OutboxMetrics {

    private static final Logger log = LoggerFactory.getLogger(OutboxMetrics.class);

    private final JdbcTemplate jdbc;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong lagMillis = new AtomicLong();

    public OutboxMetrics(JdbcTemplate jdbc, MeterRegistry meters) {
        this.jdbc = jdbc;
        Gauge.builder("stockpilot.outbox.pending", pending, AtomicLong::get)
                .description("Outbox events not yet published to Kafka").register(meters);
        Gauge.builder("stockpilot.outbox.lag", lagMillis, v -> v.get() / 1000.0).baseUnit("seconds")
                .description("Age of the oldest unpublished outbox event").register(meters);
    }

    @Scheduled(fixedDelayString = "${app.events.metrics-interval:5s}")
    public void sample() {
        try {
            jdbc.query("""
                    select count(*), coalesce(extract(epoch from now() - min(created_at)) * 1000, 0)
                    from outbox_events where published_at is null
                    """, rs -> {
                pending.set(rs.getLong(1));
                lagMillis.set(rs.getLong(2));
            });
        } catch (RuntimeException e) {
            log.debug("Outbox metrics not sampled: {}", e.getMessage());
        }
    }
}
