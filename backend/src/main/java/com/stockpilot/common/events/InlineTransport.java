package com.stockpilot.common.events;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code app.events.mode=inline}: no broker. Outbox rows go straight to the {@link EventDispatcher} in this
 * process, one at a time and in order. Same guarantees as with Kafka for a single instance: the event is
 * committed with the change, delivered at least once, and handlers deduplicate. What is lost is fan-out to
 * other services and spreading the work over consumers. Used for the free-tier demo deployment.
 * <p>
 * Handlers run outside the publisher's transaction (which holds the row locks): each gets its own, as with
 * Kafka. A handler that keeps failing is retried every pass until {@code app.events.inline-max-attempts}, then
 * logged and skipped, like Kafka's error handler giving up, so one bad event can't block the rest forever.
 */
@Component
@ConditionalOnProperty(name = "app.events.mode", havingValue = "inline")
class InlineTransport implements OutboxTransport {

    private static final Logger log = LoggerFactory.getLogger(InlineTransport.class);

    private final EventDispatcher dispatcher;
    private final ObjectMapper json;
    private final TransactionTemplate outside;
    private final int maxAttempts;

    InlineTransport(EventDispatcher dispatcher, ObjectMapper json, PlatformTransactionManager txManager,
            @Value("${app.events.inline-max-attempts:30}") int maxAttempts) {
        this.dispatcher = dispatcher;
        this.json = json;
        this.outside = new TransactionTemplate(txManager);
        this.outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        this.maxAttempts = maxAttempts;
    }

    @Override
    public Result deliver(List<Row> rows) {
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            try {
                DomainEvent event = json.readValue(r.payload(), DomainEvent.class);
                outside.executeWithoutResult(status -> dispatcher.dispatch(event));
            } catch (RuntimeException e) {
                if (r.attempts() + 1 < maxAttempts) return new Result(i, e);
                log.error("Giving up on event {} after {} attempts: {}", r.id(), r.attempts() + 1, e.toString());
            }
        }
        return new Result(rows.size(), null);
    }
}
