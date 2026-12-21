package com.stockpilot.common.events;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import com.stockpilot.common.events.OutboxTransport.Row;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves outbox rows to the {@link OutboxTransport} (Kafka, or the in-process dispatcher). Each pass locks up to 200
 * unpublished rows with {@code FOR UPDATE SKIP LOCKED} (other instances take the next rows instead of waiting),
 * delivers them in id order and marks them published, all in one transaction. A crash after delivering but
 * before commit delivers those rows again later: delivery is at-least-once, and consumers deduplicate.
 * A failed delivery stops the pass, so events of one aggregate are never published out of order.
 */
@Component
@ConditionalOnProperty(name = "app.events.publisher.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final JdbcTemplate jdbc;
    private final OutboxTransport transport;
    private final TransactionTemplate tx;
    private final Counter published;
    private final Counter failed;

    public OutboxPublisher(JdbcTemplate jdbc, OutboxTransport transport, PlatformTransactionManager txManager,
            MeterRegistry meters) {
        this.jdbc = jdbc;
        this.transport = transport;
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
                    select id, event_type, aggregate_id, payload::text, attempts from outbox_events
                    where published_at is null order by id limit 200 for update skip locked
                    """, (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5)));
            OutboxTransport.Result result = transport.deliver(rows);
            int sent = result.delivered();
            if (result.error() != null && sent < rows.size()) {
                // This row and the rest stay unpublished and go out again, in order, next pass.
                failed.increment();
                String msg = String.valueOf(result.error().getMessage());
                jdbc.update("update outbox_events set attempts = attempts + 1, last_error = ? where id = ?",
                        msg.length() > 500 ? msg.substring(0, 500) : msg, rows.get(sent).id());
                log.warn("Outbox publish of event {} failed: {}", rows.get(sent).id(), msg);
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
