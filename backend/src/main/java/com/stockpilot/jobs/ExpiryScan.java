package com.stockpilot.jobs;

import com.stockpilot.alerts.AlertService;
import com.stockpilot.alerts.AlertType;
import com.stockpilot.common.events.EventTypes;
import com.stockpilot.common.events.Outbox;
import com.stockpilot.common.tenancy.TenantTx;
import com.stockpilot.common.time.OrgClock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Nightly, per organization (its own "today"): batches with stock that expire within 30 days get
 * a NEAR_EXPIRY alert, expired ones an EXPIRED alert (closing the NEAR_EXPIRY one). Alerts on
 * batches that have since sold out are closed. Each store with new alerts gets one digest event,
 * hence one email, instead of one per batch.
 */
@Component
public class ExpiryScan {

    public static final int SOON_DAYS = 30;

    public record Result(int nearExpiry, int expired, int resolved) {}

    private final JdbcTemplate jdbc;
    private final AlertService alerts;
    private final Outbox outbox;
    private final TenantTx tenantTx;
    private final OrgClock clock;

    public ExpiryScan(JdbcTemplate jdbc, AlertService alerts, Outbox outbox, TenantTx tenantTx, OrgClock clock) {
        this.jdbc = jdbc;
        this.alerts = alerts;
        this.outbox = outbox;
        this.tenantTx = tenantTx;
        this.clock = clock;
    }

    public Result run(long orgId) {
        return tenantTx.as(orgId, () -> {
            LocalDate today = clock.today();
            int resolved = jdbc.update("""
                    update alerts a set status = 'RESOLVED', resolved_at = now(), resolution = 'Batch sold out or written off'
                    from batches b where b.id = a.batch_id and a.org_id = ? and a.status = 'OPEN'
                      and a.type in ('NEAR_EXPIRY', 'EXPIRED') and b.qty_on_hand = 0
                    """, orgId);
            List<Map<String, Object>> due = jdbc.queryForList("""
                    select b.id, b.store_id, b.variant_id, b.batch_no, b.expiry_date, b.qty_on_hand from batches b
                    where b.org_id = ? and b.qty_on_hand > 0 and b.expiry_date <= ? order by b.store_id, b.expiry_date
                    """, orgId, today.plusDays(SOON_DAYS));
            Map<Long, int[]> newByStore = new HashMap<>();
            int near = 0, expired = 0;
            for (Map<String, Object> b : due) {
                long batchId = ((Number) b.get("id")).longValue(), storeId = ((Number) b.get("store_id")).longValue();
                long variantId = ((Number) b.get("variant_id")).longValue();
                LocalDate expiry = ((java.sql.Date) b.get("expiry_date")).toLocalDate();
                String what = "Batch " + b.get("batch_no") + ", " + b.get("qty_on_hand") + " units";
                if (expiry.isBefore(today)) {
                    alerts.autoResolve(storeId, AlertType.NEAR_EXPIRY, variantId, batchId, "Expired");
                    if (alerts.raise(storeId, AlertType.EXPIRED, variantId, batchId, what + ", expired " + expiry)) {
                        expired++;
                        newByStore.computeIfAbsent(storeId, k -> new int[2])[1]++;
                    }
                } else if (alerts.raise(storeId, AlertType.NEAR_EXPIRY, variantId, batchId, what + ", expires " + expiry)) {
                    near++;
                    newByStore.computeIfAbsent(storeId, k -> new int[2])[0]++;
                }
            }
            newByStore.forEach((storeId, n) -> outbox.emit(EventTypes.EXPIRY_DIGEST, "store", String.valueOf(storeId),
                    Map.of("storeId", storeId, "nearExpiry", n[0], "expired", n[1])));
            return new Result(near, expired, resolved);
        });
    }
}
