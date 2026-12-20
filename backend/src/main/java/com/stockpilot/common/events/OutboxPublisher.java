package com.stockpilot.common.events;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves outbox rows to Kafka. Each pass locks up to 200 unpublished rows with
 * {@code FOR UPDATE SKIP LOCKED} (other instances take the next rows instead of waiting), sends
 * them in id order (asynchronously, then waits for the acks) and marks them published, all in one transaction. A crash after sending but
 * before commit re-sends those rows later: delivery is at-least-once, and consumers deduplicate.
 * A send that fails stops the pass, so events of one aggregate are never published out of order.
 */
@Component
@ConditionalOnProperty(name = "app.events.publisher.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private record Row(long id, String type, String key, String payload) {}

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;
    private final Counter published;
    private final Counter failed;

    public OutboxPublisher(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, PlatformTransactionManager txManager,
            MeterRegistry meters) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.tx = new TransactionTemplate(txManager);
        this.published = meters.counter("stockpilot.outbox.published");
        this.failed = meters.counter("stockpilot.outbox.failed");
    }

    @Scheduled(fixedDelayString = "${app.events.publish-interval:1s}")
    public void run() {
        while (publishBatch() == 200) {
            // a full batch: there may be more waiting
        }
    }

    /** @return how many rows were published */
    public int publishBatch() {
        Integer n = tx.execute(status -> {
            List<Row> rows = jdbc.query("""
                    select id, event_type, aggregate_id, payload::text from outbox_events
                    where published_at is null order by id limit 200 for update skip locked
                    """, (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)));
            // Send the whole batch without waiting, then collect the acks in order. The idempotent
            // producer keeps per-partition order, so events of one aggregate arrive in sequence.
            List<java.util.concurrent.CompletableFuture<?>> acks = new java.util.ArrayList<>();
            for (Row r : rows) acks.add(kafka.send(r.type(), r.key(), r.payload()));
            int sent = 0;
            for (int i = 0; i < rows.size(); i++) {
                Row r = rows.get(i);
                try {
                    acks.get(i).get(30, TimeUnit.SECONDS);
                } catch (Exception e) {
                    if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    failed.increment();
                    String msg = String.valueOf(e.getMessage());
                    jdbc.update("update outbox_events set attempts = attempts + 1, last_error = ? where id = ?",
                            msg.length() > 500 ? msg.substring(0, 500) : msg, r.id());
                    log.warn("Outbox publish of event {} failed: {}", r.id(), msg);
                    // Stop here: this row and the rest stay unpublished and go out again, in order,
                    // next pass (rows after it may be delivered twice; consumers deduplicate).
                    break;
                }
                sent++;
            }
            if (sent > 0) {
                jdbc.batchUpdate("update outbox_events set published_at = now(), attempts = attempts + 1 where id = ?",
                        rows.subList(0, sent).stream().map(r -> new Object[] {r.id()}).toList());
            }
            return sent;
        });
        if (n != null && n > 0) published.increment(n);
        return n == null ? 0 : n;
    }
}
