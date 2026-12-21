package com.stockpilot.alerts;

import com.stockpilot.alerts.AlertDtos.AlertRow;
import com.stockpilot.alerts.AlertDtos.AlertSummary;
import com.stockpilot.alerts.AlertDtos.Status;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.events.EventTypes;
import com.stockpilot.common.events.Outbox;
import com.stockpilot.common.persistence.Hql;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.common.web.PageResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Alerts are raised by event handlers and nightly jobs, deduplicated by a partial unique index
 * (one OPEN alert per store, type, item and batch), resolved automatically when the condition
 * clears or by a manager. Raising a new one emits alert.raised for notifications.
 * Written with plain SQL: these paths run in jobs and consumers, and must filter by org themselves.
 */
@Service
public class AlertService {

    @PersistenceContext
    private EntityManager em;

    private final JdbcTemplate jdbc;
    private final Outbox outbox;
    private final StoreAccessService access;

    public AlertService(JdbcTemplate jdbc, Outbox outbox, StoreAccessService access) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.access = access;
    }

    /** @return true if a new alert was opened (false: the same one is already open) */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean raise(long storeId, AlertType type, long variantId, Long batchId, String message) {
        long org = TenantContext.current();
        List<Long> ids = jdbc.queryForList("""
                insert into alerts (org_id, store_id, type, variant_id, batch_id, message) values (?, ?, ?, ?, ?, ?)
                on conflict (store_id, type, variant_id, coalesce(batch_id, 0)) where status = 'OPEN' do nothing
                returning id
                """, Long.class, org, storeId, type.name(), variantId, batchId, message);
        if (ids.isEmpty()) return false;
        outbox.emit(EventTypes.ALERT_RAISED, "alert", String.valueOf(ids.getFirst()),
                Map.of("alertId", ids.getFirst(), "type", type.name(), "storeId", storeId));
        return true;
    }

    /** Closes open alerts of this kind whose condition has cleared. batchId null = any batch. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int autoResolve(long storeId, AlertType type, long variantId, Long batchId, String why) {
        return jdbc.update("update alerts set status = 'RESOLVED', resolved_at = now(), resolution = ? "
                        + "where org_id = ? and store_id = ? and type = ? and variant_id = ? and status = 'OPEN'"
                        + (batchId == null ? "" : " and batch_id = " + batchId),
                why, TenantContext.current(), storeId, type.name(), variantId);
    }

    @Transactional
    public AlertRow resolve(long alertId, String note) {
        List<?> found = em.createNativeQuery("select store_id, status from alerts where id = :id and org_id = :org")
                .setParameter("id", alertId).setParameter("org", TenantContext.current()).getResultList();
        if (found.isEmpty()) throw ApiException.notFound("Alert");
        Object[] row = (Object[]) found.getFirst();
        access.requireManaged(((Number) row[0]).longValue());
        if (!"OPEN".equals(row[1])) throw ApiException.conflict("ALERT_RESOLVED", "This alert is already resolved");
        jdbc.update("update alerts set status = 'RESOLVED', resolved_at = now(), resolved_by = ?, resolution = ? where id = ?",
                CurrentUser.get().userId(), note == null || note.isBlank() ? "Resolved" : note.trim(), alertId);
        return list(((Number) row[0]).longValue(), null, null, alertId, 0, 1).items().getFirst();
    }

    @Transactional(readOnly = true)
    public PageResponse<AlertRow> list(long storeId, Status status, AlertType type, int page, int size) {
        access.requireManaged(storeId);
        return list(storeId, status, type, null, page, size);
    }

    private PageResponse<AlertRow> list(long storeId, Status status, AlertType type, Long id, int page, int size) {
        Hql h = new Hql().where("a.store_id = :store").param("store", storeId)
                .where("a.org_id = :org").param("org", TenantContext.current())
                .where("a.status = :status", "status", status == null ? null : status.name())
                .where("a.type = :type", "type", type == null ? null : type.name())
                .where("a.id = :id", "id", id);
        // Native (alerts are plain rows, not an entity): org_id is filtered explicitly above.
        String from = " from alerts a join product_variants v on v.id = a.variant_id join products p on p.id = v.product_id"
                + " left join batches b on b.id = a.batch_id left join users u on u.id = a.resolved_by" + h.clause();
        var q = em.createNativeQuery("select a.id, a.type, a.status, v.id as vid, v.sku, p.name as pname, v.name as vname, "
                + "b.batch_no, b.expiry_date, a.message, a.created_at, a.resolved_at, u.name as uname, a.resolution" + from
                + " order by a.status, a.created_at desc, a.id desc");
        var cq = em.createNativeQuery("select count(*)" + from);
        h.params().forEach((k, v) -> { q.setParameter(k, v); cq.setParameter(k, v); });
        @SuppressWarnings("unchecked")
        List<Object[]> rows = q.setFirstResult(page * size).setMaxResults(size).getResultList();
        List<AlertRow> items = rows.stream().map(r -> new AlertRow(((Number) r[0]).longValue(), AlertType.valueOf((String) r[1]),
                Status.valueOf((String) r[2]), ((Number) r[3]).longValue(), String.valueOf(r[4]), (String) r[5], (String) r[6],
                (String) r[7], toDate(r[8]), (String) r[9], toInstant(r[10]), toInstant(r[11]), (String) r[12], (String) r[13]))
                .toList();
        long total = ((Number) cq.getSingleResult()).longValue();
        return new PageResponse<>(items, page, size, total, (int) Math.ceil(total / (double) size));
    }

    @Transactional(readOnly = true)
    public AlertSummary summary(long storeId) {
        access.requireManaged(storeId);
        Map<AlertType, Long> by = new EnumMap<>(AlertType.class);
        jdbc.query("select type, count(*) from alerts where org_id = ? and store_id = ? and status = 'OPEN' group by type",
                rs -> { by.put(AlertType.valueOf(rs.getString(1)), rs.getLong(2)); }, TenantContext.current(), storeId);
        long open = by.values().stream().mapToLong(Long::longValue).sum();
        return new AlertSummary(open, by.getOrDefault(AlertType.LOW_STOCK, 0L), by.getOrDefault(AlertType.NEAR_EXPIRY, 0L),
                by.getOrDefault(AlertType.EXPIRED, 0L), by.getOrDefault(AlertType.LEDGER_MISMATCH, 0L));
    }

    private static LocalDate toDate(Object o) {
        return o == null ? null : o instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) o;
    }

    private static Instant toInstant(Object o) {
        if (o == null) return null;
        if (o instanceof Instant i) return i;
        if (o instanceof java.sql.Timestamp t) return t.toInstant();
        if (o instanceof java.time.OffsetDateTime odt) return odt.toInstant();
        throw new IllegalStateException("Unexpected time type " + o.getClass());
    }
}
