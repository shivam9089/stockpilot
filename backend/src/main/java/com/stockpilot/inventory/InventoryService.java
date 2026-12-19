package com.stockpilot.inventory;

import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.catalog.ProductVariantRepository;
import com.stockpilot.common.error.ApiException;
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
 * The only way stock changes. Every caller (adjustments now; sales, receipts, transfers later)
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
            BigDecimal unitCost) {}

    private final StockLevelRepository levels;
    private final BatchRepository batches;
    private final StockMovementRepository movements;
    private final ProductVariantRepository variants;

    public InventoryService(StockLevelRepository levels, BatchRepository batches, StockMovementRepository movements,
            ProductVariantRepository variants) {
        this.levels = levels;
        this.batches = batches;
        this.movements = movements;
        this.variants = variants;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<StockMovement> post(Store store, MovementType type, String refType, Long refId, List<StockLine> lines) {
        Set<Long> seen = new HashSet<>();
        for (StockLine l : lines) {
            if (l.qtyDelta() == 0) throw ApiException.badRequest("VALIDATION_FAILED", "Quantity can't be 0");
            if (!seen.add(l.variantId())) {
                throw ApiException.badRequest("DUPLICATE_LINE", "Each variant may appear only once per posting");
            }
        }
        Map<Long, ProductVariant> byId = variants.findAllWithProduct(seen).stream()
                .collect(Collectors.toMap(ProductVariant::getId, Function.identity()));
        if (byId.size() != seen.size()) throw ApiException.badRequest("VARIANT_NOT_FOUND", "Unknown product variant");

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
                if (level.getAvailable() < needed) throw insufficient(variant, level.getAvailable());
                for (var take : picks(store, variant, line.batchId(), needed)) {
                    out.add(apply(store, variant, level, take.batch(), -take.qty(), type, refType, refId, by));
                }
            }
        }
        return out;
    }

    private record Pick(Batch batch, int qty) {}

    /** Which batches a removal comes out of: the named one, or FEFO across all with stock. */
    private List<Pick> picks(Store store, ProductVariant variant, Long batchId, int needed) {
        if (batchId != null) {
            Batch b = batches.findById(batchId)
                    .filter(x -> x.getStore().getId().equals(store.getId()) && x.getVariant().getId().equals(variant.getId()))
                    .orElseThrow(() -> ApiException.badRequest("BATCH_NOT_FOUND", "Batch not found for this item in this store"));
            if (b.getQtyOnHand() < needed) throw insufficient(variant, b.getQtyOnHand());
            return List.of(new Pick(b, needed));
        }
        List<Pick> out = new ArrayList<>();
        int left = needed;
        for (Batch b : batches.findFefo(store.getId(), variant.getId())) {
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
        String batchNo = line.batchNo() == null || line.batchNo().isBlank() ? Batch.NO_BATCH : line.batchNo().trim();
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

    private static ApiException insufficient(ProductVariant v, int available) {
        return ApiException.conflict("INSUFFICIENT_STOCK",
                "Only " + available + " of " + v.getProduct().getName() + " " + v.getName() + " available");
    }
}
