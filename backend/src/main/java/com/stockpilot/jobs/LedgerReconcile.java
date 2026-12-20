package com.stockpilot.jobs;

import com.stockpilot.alerts.AlertService;
import com.stockpilot.alerts.AlertType;
import com.stockpilot.common.tenancy.TenantTx;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Nightly check of the core invariant: for every (store, item), the cached on_hand equals the sum
 * of its batches and the sum of its ledger movements. Every write path keeps them equal, so a
 * mismatch means a bug or a manual database edit: raise LEDGER_MISMATCH (and email) rather than
 * silently "fix" it.
 */
@Component
public class LedgerReconcile {

    private final JdbcTemplate jdbc;
    private final AlertService alerts;
    private final TenantTx tenantTx;

    public LedgerReconcile(JdbcTemplate jdbc, AlertService alerts, TenantTx tenantTx) {
        this.jdbc = jdbc;
        this.alerts = alerts;
        this.tenantTx = tenantTx;
    }

    /** @return number of (store, item) rows that don't balance */
    public int run(long orgId) {
        return tenantTx.as(orgId, () -> {
            List<Map<String, Object>> bad = jdbc.queryForList("""
                    select l.store_id, l.variant_id, l.on_hand,
                           coalesce((select sum(b.qty_on_hand) from batches b
                                     where b.store_id = l.store_id and b.variant_id = l.variant_id), 0) as batches,
                           coalesce((select sum(m.qty_delta) from stock_movements m
                                     where m.store_id = l.store_id and m.variant_id = l.variant_id), 0) as ledger
                    from stock_levels l where l.org_id = ?
                    """, orgId).stream()
                    .filter(r -> ((Number) r.get("on_hand")).longValue() != ((Number) r.get("batches")).longValue()
                            || ((Number) r.get("on_hand")).longValue() != ((Number) r.get("ledger")).longValue())
                    .toList();
            for (Map<String, Object> r : bad) {
                alerts.raise(((Number) r.get("store_id")).longValue(), AlertType.LEDGER_MISMATCH,
                        ((Number) r.get("variant_id")).longValue(), null,
                        "On hand " + r.get("on_hand") + ", batches " + r.get("batches") + ", ledger " + r.get("ledger"));
            }
            return bad.size();
        });
    }
}
