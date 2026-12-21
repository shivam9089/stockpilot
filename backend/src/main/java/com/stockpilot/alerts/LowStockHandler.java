package com.stockpilot.alerts;

import com.stockpilot.common.events.DomainEvent;
import com.stockpilot.common.events.EventHandler;
import com.stockpilot.common.events.EventTypes;
import com.stockpilot.common.tenancy.TenantContext;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * stock.changed → is this item now at or below its reorder level in this store? Then open a
 * LOW_STOCK alert (deduplicated); if it's back above, close the open one. Reads the current
 * balance rather than trusting the event, so late or repeated events can't flip it wrongly.
 */
@Component
public class LowStockHandler implements EventHandler {

    private final JdbcTemplate jdbc;
    private final AlertService alerts;

    public LowStockHandler(JdbcTemplate jdbc, AlertService alerts) {
        this.jdbc = jdbc;
        this.alerts = alerts;
    }

    @Override
    public String name() {
        return "low-stock-alerts";
    }

    @Override
    public Set<String> types() {
        return Set.of(EventTypes.STOCK_CHANGED);
    }

    @Override
    public void handle(DomainEvent event) {
        long storeId = event.longValue("storeId"), variantId = event.longValue("variantId");
        var rows = jdbc.queryForList("""
                select l.on_hand, v.reorder_level, v.active and p.active as active
                from stock_levels l join product_variants v on v.id = l.variant_id join products p on p.id = v.product_id
                where l.org_id = ? and l.store_id = ? and l.variant_id = ?
                """, TenantContext.current(), storeId, variantId);
        if (rows.isEmpty()) return;
        Map<String, Object> r = rows.getFirst();
        int onHand = ((Number) r.get("on_hand")).intValue(), level = ((Number) r.get("reorder_level")).intValue();
        if (Boolean.TRUE.equals(r.get("active")) && level > 0 && onHand <= level) {
            alerts.raise(storeId, AlertType.LOW_STOCK, variantId, null,
                    onHand == 0 ? "Out of stock (reorder level " + level + ")" : "Only " + onHand + " left (reorder level " + level + ")");
        } else {
            alerts.autoResolve(storeId, AlertType.LOW_STOCK, variantId, null, "Stock is back above the reorder level");
        }
    }
}
