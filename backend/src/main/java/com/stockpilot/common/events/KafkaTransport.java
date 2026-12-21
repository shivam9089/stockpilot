package com.stockpilot.common.events;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Sends the whole batch without waiting, then collects the acks in order. The idempotent producer keeps
 * per-partition order, so events of one aggregate arrive in sequence. Rows after a failed one may already
 * have been sent; they go again next pass and consumers deduplicate them.
 */
class KafkaTransport implements OutboxTransport {

    private final KafkaTemplate<String, String> kafka;

    KafkaTransport(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public Result deliver(List<Row> rows) {
        List<CompletableFuture<?>> acks = new ArrayList<>();
        for (Row r : rows) acks.add(kafka.send(r.type(), r.key(), r.payload()));
        for (int i = 0; i < rows.size(); i++) {
            try {
                acks.get(i).get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                return new Result(i, e);
            }
        }
        return new Result(rows.size(), null);
    }
}
