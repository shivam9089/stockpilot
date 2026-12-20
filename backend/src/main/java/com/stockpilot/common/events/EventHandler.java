package com.stockpilot.common.events;

import java.util.Set;

/**
 * A consumer of domain events. Runs inside a transaction as the event's organization (no signed-in
 * user). The dispatcher guarantees each event reaches each handler's {@link #handle} effect once,
 * however often Kafka delivers it.
 */
public interface EventHandler {

    /** Stable name: part of the idempotency key in processed_events. Never rename a deployed one. */
    String name();

    Set<String> types();

    void handle(DomainEvent event);
}
