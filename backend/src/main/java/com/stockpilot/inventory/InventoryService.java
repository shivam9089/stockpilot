package com.stockpilot.inventory;

import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.catalog.ProductVariantRepository;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.events.EventTypes;
import com.stockpilot.common.events.Outbox;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.store.Store;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only way stock changes. Every caller (adjustments, sales, returns; receipts and transfers later)
 * posts lines here, and for each line this service, in one transaction:
 * <ol>
 *   <li>locks the (store, variant) stock row (SELECT … FOR UPDATE), lines sorted by variant id so
 *       two multi-line postings can't deadlock;</li>
 *   <li>picks or creates the batch (decrements without a batch go FEFO: earliest expiry first);</li>
 *   <li>updates the batch and the cached on_hand, and appends a ledger row with the new balance.</li>
 * </ol>
 * Invariant: on_hand = Σ batch qty = Σ ledger deltas, for every (store, variant).
 */
@Service
public class InventoryService {

    /** qtyDelta > 0 receives stock (batchNo/expiry/unitCost describe the lot); < 0 removes it. */
    public record StockLine(long variantId, int qtyDelta, Long batchId, String batchNo, LocalDate expiryDate,
            BigDecimal unitCost) {

        public static StockLine remove(long variantId, int qty) {
            return new StockLine(variantId, -qty, null, null, null, null);
        }

        /** Back into a known batch (returns, cancellations). */
        public static StockLine restock(long variantId, long batchId, int qty) {
            return new StockLine(variantId, qty, batchId, null, null, null);
        }
    }

    /**
     * @param consumeReservation removals also release the same quantity from {@code reserved}
     *     (an order that reserved stock is now taking it), so they are checked against on_hand,
     *     not against available.
     * @param sellableOn if set, FEFO removals skip batches that expired before this date (selling);
     *     if null they may take any batch (write-offs, corrections).
     */
    public record Options(boolean consumeReservation, LocalDate sellableOn) {
        public static final Options DEFAULT = new Options(false, null);

        public static Options sale(LocalDate today) {
            return new Options(true, today);
        }
    }

    private final StockLevelRepository levels;
    private final BatchRepository batches;
    private final StockMovementRepository movements;
    private final ProductVariantRepository variants;
    private final Outbox outbox;

    public InventoryService(StockLevelRepository levels, BatchRepository batches, StockMovementRepository movements,
            ProductVariantRepository variants, Outbox outbox) {
        this.levels = levels;
        this.batches = batches;
        this.movements = movements;
        this.variants = variants;
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<StockMovement> post(Store store, MovementType type, String refType, Long refId, List<StockLine> lines) {
        return post(store, type, refType, refId, lines, Options.DEFAULT);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<StockMovement> post(Store store, MovementType type, String refType, Long refId, List<StockLine> lines,
            Options options) {
        // A variant may appear more than once only when each line is about a different batch
        // (a delivery of two lots, a return into two batches). Two lines that would land in the
        // same place, or two FEFO removals of one variant, are a client mistake.
        Set<List<Object>> seen = new HashSet<>();
        Set<Long> fefoRemovals = new HashSet<>();
        Set<Long> variantIds = new HashSet<>();
        for (StockLine l : lines) {
            if (l.qtyDelta() == 0) throw ApiException.badRequest("VALIDATION_FAILED", "Quantity can't be 0");
            boolean in = l.qtyDelta() > 0;
            String lot = in && l.batchId() == null ? normalBatchNo(l.batchNo()) : null;
            boolean fresh = seen.add(java.util.Arrays.asList(l.variantId(), l.batchId(), in, lot));
            boolean fefoTwice = !in && l.batchId() == null && !fefoRemovals.add(l.variantId());
            if (!fresh || fefoTwice) {
                throw ApiException.badRequest("DUPLICATE_LINE", "Each variant may appear only once per batch in a posting");
            }
            variantIds.add(l.variantId());
        }
        Map<Long, ProductVariant> byId = variants.findAllWithProduct(variantIds).stream()
                .collect(Collectors.toMap(ProductVariant::getId, Function.identity()));
        if (byId.size() != variantIds.size()) throw ApiException.badRequest("VARIANT_NOT_FOUND", "Unknown product variant");

        AuthUser user = CurrentUser.orNull();
        long orgId = TenantContext.current();
        List<StockMovement> out = new ArrayList<>();
        for (StockLine line : lines.stream().sorted(Comparator.comparingLong(StockLine::variantId)).toList()) {
            ProductVariant variant = byId.get(line.variantId());
            levels.ensureRow(orgId, store.getId(), variant.getId());
            StockLevel level = levels.lock(store.getId(), variant.getId()).orElseThrow();
            Long by = user == null ? null : user.userId();
            if (line.qtyDelta() > 0) {
                Batch batch = receivingBatch(store, variant, line);
                out.add(apply(store, variant, level, batch, line.qtyDelta(), type, refType, refId, by));
            } else {
                int needed = -line.qtyDelta();
                if (options.consumeReservation()) {
                    if (level.getReserved() < needed) {
                        throw new IllegalStateException("Committing " + needed + " but only " + level.getReserved()
                                + " reserved for variant " + variant.getId());
                    }
                    level.addReserved(-needed);
                } else if (level.getAvailable() < needed) {
                    throw insufficient(variant, level.getAvailable());
                }
                for (var take : picks(store, variant, line.batchId(), needed, options.sellableOn())) {
                    out.add(apply(store, variant, level, take.batch(), -take.qty(), type, refType, refId, by));
                }
            }
        }
        // One stock.changed per (store, variant) touched, in the same transaction (outbox):
        // low-stock alerts and anything else downstream react after commit.
        for (Long variantId : new java.util.TreeSet<>(variantIds)) {
            outbox.emit(EventTypes.STOCK_CHANGED, "stock", store.getId() + ":" + variantId,
                    Map.of("storeId", store.getId(), "variantId", variantId));
        }
        return out;
    }

    private record Pick(Batch batch, int qty) {}

    /** Which batches a removal comes out of: the named one, or FEFO across all with stock. */
    private List<Pick> picks(Store store, ProductVariant variant, Long batchId, int needed, LocalDate sellableOn) {
        if (batchId != null) {
            Batch b = batches.findById(batchId)
                    .filter(x -> x.getStore().getId().equals(store.getId()) && x.getVariant().getId().equals(variant.getId()))
                    .orElseThrow(() -> ApiException.badRequest("BATCH_NOT_FOUND", "Batch not found for this item in this store"));
            if (b.getQtyOnHand() < needed) throw insufficient(variant, b.getQtyOnHand());
            return List.of(new Pick(b, needed));
        }
        List<Pick> out = new ArrayList<>();
        int left = needed;
        List<Batch> candidates = sellableOn == null ? batches.findFefo(store.getId(), variant.getId())
                : batches.findSellable(store.getId(), variant.getId(), sellableOn);
        for (Batch b : candidates) {
            int take = Math.min(left, b.getQtyOnHand());
            out.add(new Pick(b, take));
            left -= take;
            if (left == 0) return out;
        }
        throw insufficient(variant, needed - left);
    }

    private Batch receivingBatch(Store store, ProductVariant variant, StockLine line) {
        if (line.batchId() != null) {
            return batches.findById(line.batchId())
                    .filter(x -> x.getStore().getId().equals(store.getId()) && x.getVariant().getId().equals(variant.getId()))
                    .orElseThrow(() -> ApiException.badRequest("BATCH_NOT_FOUND", "Batch not found for this item in this store"));
        }
        String batchNo = normalBatchNo(line.batchNo());
        var existing = batches.findByStoreIdAndVariantIdAndBatchNo(store.getId(), variant.getId(), batchNo);
        if (existing.isPresent()) {
            Batch b = existing.get();
            if (line.expiryDate() != null && !line.expiryDate().equals(b.getExpiryDate())) {
                throw ApiException.conflict("BATCH_EXPIRY_MISMATCH",
                        "Batch " + batchNo + " already exists with expiry " + b.getExpiryDate());
            }
            return b;
        }
        if (variant.getProduct().isTracksExpiry() && line.expiryDate() == null) {
            throw ApiException.badRequest("EXPIRY_REQUIRED", variant.getProduct().getName() + " tracks expiry: give an expiry date");
        }
        BigDecimal cost = line.unitCost() != null ? line.unitCost() : variant.getCostPrice();
        return batches.save(new Batch(store, variant, batchNo, line.expiryDate(), cost));
    }

    private StockMovement apply(Store store, ProductVariant variant, StockLevel level, Batch batch, int delta,
            MovementType type, String refType, Long refId, Long by) {
        batch.addQty(delta);
        level.addOnHand(delta);
        return movements.save(new StockMovement(store, variant, batch, delta, level.getOnHand(), type, refType, refId, by));
    }

    private static String normalBatchNo(String batchNo) {
        return batchNo == null || batchNo.isBlank() ? Batch.NO_BATCH : batchNo.trim();
    }

    private static ApiException insufficient(ProductVariant v, int available) {
        return ApiException.conflict("INSUFFICIENT_STOCK",
                "Only " + available + " of " + v.getProduct().getName() + " " + v.getName() + " available");
    }
}
