package com.stockpilot.common.events;

import com.stockpilot.common.tenancy.TenantContext;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Hands an event to every handler that wants it. Per handler, in one transaction as the event's
 * tenant: record (handler, eventId) in processed_events, and only if that row is new, run the
 * handler. A duplicate delivery inserts nothing and is skipped; a handler that throws rolls back its
 * marker too, so the redelivery tries it again. Handlers that already succeeded are not repeated.
 */
@Component
public class EventDispatcher {

    private final List<EventHandler> handlers;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public EventDispatcher(List<EventHandler> handlers, JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.handlers = handlers;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
    }

    public void dispatch(DomainEvent event) {
        for (EventHandler h : handlers) {
            if (!h.types().contains(event.type())) continue;
            TenantContext.callAs(event.orgId(), () -> tx.execute(status -> {
                int fresh = jdbc.update("insert into processed_events (consumer, event_id) values (?, ?) on conflict do nothing",
                        h.name(), event.eventId());
                if (fresh == 1) h.handle(event);
                return null;
            }));
        }
    }
}
