package com.stockpilot.jobs;

import com.stockpilot.catalog.Supplier;
import com.stockpilot.catalog.SupplierRepository;
import com.stockpilot.common.tenancy.TenantTx;
import com.stockpilot.purchasing.PurchasingDtos.PoLineRequest;
import com.stockpilot.purchasing.PurchasingService;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Nightly: for every store, items whose on-hand plus what is already on order (open POs) is at or
 * below the reorder level get the reorder quantity on a draft PO to the product's preferred
 * supplier, one PO per (store, supplier). Items already on an open PO aren't ordered twice, so
 * re-running is harmless. Items with no preferred supplier are left for a person to order.
 */
@Component
public class Reorder {

    public record Result(int purchaseOrders, int lines) {}

    private final JdbcTemplate jdbc;
    private final TenantTx tenantTx;
    private final PurchasingService purchasing;
    private final StoreRepository stores;
    private final SupplierRepository suppliers;

    public Reorder(JdbcTemplate jdbc, TenantTx tenantTx, PurchasingService purchasing, StoreRepository stores,
            SupplierRepository suppliers) {
        this.jdbc = jdbc;
        this.tenantTx = tenantTx;
        this.purchasing = purchasing;
        this.stores = stores;
        this.suppliers = suppliers;
    }

    public Result run(long orgId) {
        return tenantTx.as(orgId, () -> {
            List<Map<String, Object>> due = jdbc.queryForList("""
                    select l.store_id, p.supplier_id, v.id as variant_id, v.reorder_qty, v.cost_price, l.on_hand, v.reorder_level
                    from stock_levels l
                    join product_variants v on v.id = l.variant_id
                    join products p on p.id = v.product_id
                    join stores s on s.id = l.store_id
                    join suppliers sp on sp.id = p.supplier_id
                    where l.org_id = ? and v.active and p.active and s.active and sp.active
                      and v.reorder_level > 0 and v.reorder_qty > 0
                      and l.on_hand + coalesce((select sum(pl.qty_ordered - pl.qty_received)
                              from purchase_order_lines pl join purchase_orders po on po.id = pl.po_id
                              where po.store_id = l.store_id and pl.variant_id = l.variant_id
                                and po.status in ('DRAFT', 'SENT', 'PARTIALLY_RECEIVED')), 0) <= v.reorder_level
                    order by l.store_id, p.supplier_id, v.id
                    """, orgId);
            Map<List<Long>, List<PoLineRequest>> groups = new LinkedHashMap<>();
            for (Map<String, Object> r : due) {
                List<Long> key = List.of(((Number) r.get("store_id")).longValue(), ((Number) r.get("supplier_id")).longValue());
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(new PoLineRequest(
                        ((Number) r.get("variant_id")).longValue(), ((Number) r.get("reorder_qty")).intValue(),
                        (java.math.BigDecimal) r.get("cost_price")));
            }
            int lines = 0;
            for (var g : groups.entrySet()) {
                Store store = stores.findById(g.getKey().get(0)).orElseThrow();
                Supplier supplier = suppliers.findById(g.getKey().get(1)).orElseThrow();
                purchasing.createAuto(store, supplier, g.getValue(), "Drafted by the nightly reorder job: "
                        + g.getValue().size() + (g.getValue().size() == 1 ? " item" : " items") + " at or below the reorder level");
                lines += g.getValue().size();
            }
            return new Result(groups.size(), lines);
        });
    }
}
