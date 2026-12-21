package com.stockpilot.inventory;

import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.catalog.ProductVariantRepository;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.store.Store;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Holds stock for open orders (stock_levels.reserved) without touching batches or the ledger:
 * nothing has left the shelf yet. Payment later turns the hold into a SALE posting
 * ({@link InventoryService.Options#sale}); cancelling or expiring the order releases it.
 */
@Service
public class StockReservations {

    public record Need(long variantId, int qty) {}

    private final Map<ReservationMode, ReservationStrategy> strategies = new EnumMap<>(ReservationMode.class);
    private final ReservationMode defaultMode;
    private final StockLevelRepository levels;
    private final BatchRepository batches;
    private final ProductVariantRepository variants;

    public StockReservations(List<ReservationStrategy> all,
            @Value("${app.sales.reservation-mode:CONDITIONAL}") ReservationMode defaultMode,
            StockLevelRepository levels, BatchRepository batches, ProductVariantRepository variants) {
        all.forEach(s -> strategies.put(s.mode(), s));
        this.defaultMode = defaultMode;
        this.levels = levels;
        this.batches = batches;
        this.variants = variants;
    }

    public ReservationMode defaultMode() {
        return defaultMode;
    }

    /**
     * All or nothing: the first line that can't be held throws 409 OUT_OF_STOCK (with the variant
     * and what is available) and the caller's transaction rolls back every earlier hold.
     * Rows are taken in variant-id order so two multi-line orders can't deadlock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(Store store, List<Need> needs, ReservationMode mode, LocalDate today) {
        ReservationStrategy strategy = strategies.get(mode);
        long orgId = TenantContext.current();
        for (var e : merged(needs).entrySet()) {
            if (!strategy.tryReserve(orgId, store.getId(), e.getKey(), e.getValue(), today)) {
                throw outOfStock(store.getId(), e.getKey(), today);
            }
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(Store store, List<Need> needs) {
        long orgId = TenantContext.current();
        for (var e : merged(needs).entrySet()) {
            if (levels.release(orgId, store.getId(), e.getKey(), e.getValue()) != 1) {
                throw new IllegalStateException("Releasing more than is reserved: store " + store.getId()
                        + ", variant " + e.getKey() + ", qty " + e.getValue());
            }
        }
    }

    private static TreeMap<Long, Integer> merged(List<Need> needs) {
        TreeMap<Long, Integer> byVariant = new TreeMap<>(); // sorted: fixed lock order
        for (Need n : needs) {
            if (n.qty() <= 0) throw new IllegalArgumentException("qty must be positive");
            byVariant.merge(n.variantId(), n.qty(), Integer::sum);
        }
        return byVariant;
    }

    private ApiException outOfStock(long storeId, long variantId, LocalDate today) {
        int available = levels.availableByVariant(storeId, List.of(variantId)).getOrDefault(variantId, 0);
        int sellable = (int) Math.max(0, available - batches.expiredQty(storeId, variantId, today));
        String name = variants.findAllWithProduct(List.of(variantId)).stream().findFirst()
                .map(ProductVariant::displayName).orElse("this item");
        return ApiException.conflict("OUT_OF_STOCK", "Only " + sellable + " of " + name + " left")
                .with("variantId", variantId).with("available", sellable);
    }
}
