package com.stockpilot.common.events;

import com.stockpilot.common.tenancy.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The write side of the transactional outbox. Must be called inside the transaction that makes
 * the change: the event row commits or rolls back with it, so there is never an event for a
 * change that didn't happen, nor a change whose event got lost (the dual-write problem of
 * calling kafkaTemplate.send() inside a transaction).
 */
@Component
public class Outbox {

    @PersistenceContext
    private EntityManager em;

    private final ObjectMapper json;

    public Outbox(ObjectMapper json) {
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID emit(String type, String aggregateType, String aggregateId, Map<String, Object> data) {
        long org = TenantContext.current();
        if (org <= 0) throw new IllegalStateException("Events need a tenant (got " + org + ")");
        DomainEvent event = new DomainEvent(UUID.randomUUID(), type, org, Instant.now(), data);
        em.createNativeQuery("""
                insert into outbox_events (event_id, org_id, event_type, aggregate_type, aggregate_id, payload)
                values (:id, :org, :type, :aggType, :aggId, cast(:payload as jsonb))
                """)
                .setParameter("id", event.eventId())
                .setParameter("org", org)
                .setParameter("type", type)
                .setParameter("aggType", aggregateType)
                .setParameter("aggId", aggregateId)
                .setParameter("payload", json.writeValueAsString(event))
                .executeUpdate();
        return event.eventId();
    }
}
