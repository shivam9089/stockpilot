package com.stockpilot.common.events;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * What travels through the outbox and Kafka. {@code eventId} lets consumers drop duplicates;
 * {@code orgId} is the tenant the handler runs as. Data is a small map, not an entity snapshot:
 * handlers re-read the current state, which is authoritative.
 */
public record DomainEvent(UUID eventId, String type, long orgId, Instant occurredAt, Map<String, Object> data) {

    public long longValue(String key) {
        return ((Number) data.get(key)).longValue();
    }
}
