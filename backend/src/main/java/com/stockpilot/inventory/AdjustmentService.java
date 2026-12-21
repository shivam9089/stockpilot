package com.stockpilot.inventory;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.inventory.InventoryDtos.AdjustmentRequest;
import com.stockpilot.inventory.InventoryDtos.AdjustmentResponse;
import com.stockpilot.inventory.InventoryDtos.MovementRow;
import com.stockpilot.inventory.InventoryService.StockLine;
import com.stockpilot.store.Store;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Manual stock changes: opening stock, counts, damage, theft, expiry write-offs. */
@Service
public class AdjustmentService {

    private final StoreAccessService access;
    private final StockAdjustmentRepository adjustments;
    private final InventoryService inventory;

    public AdjustmentService(StoreAccessService access, StockAdjustmentRepository adjustments, InventoryService inventory) {
        this.access = access;
        this.adjustments = adjustments;
        this.inventory = inventory;
    }

    @Transactional
    public AdjustmentResponse create(long storeId, AdjustmentRequest req) {
        Store store = access.require(storeId);
        if (!store.isActive()) throw ApiException.conflict("STORE_INACTIVE", "This store is deactivated");
        boolean opening = req.reason() == AdjustmentReason.OPENING_STOCK;
        if (opening && req.lines().stream().anyMatch(l -> l.qtyDelta() < 0)) {
            throw ApiException.badRequest("VALIDATION_FAILED", "Opening stock can only add quantities");
        }
        if (!opening && req.reason() != AdjustmentReason.COUNT_CORRECTION && req.reason() != AdjustmentReason.OTHER
                && req.lines().stream().anyMatch(l -> l.qtyDelta() > 0)) {
            throw ApiException.badRequest("VALIDATION_FAILED", req.reason() + " can only remove stock");
        }
        StockAdjustment adj = adjustments.save(new StockAdjustment(store, req.reason(), blankToNull(req.note())));
        List<StockLine> lines = req.lines().stream()
                .map(l -> new StockLine(l.variantId(), l.qtyDelta(), l.batchId(), l.batchNo(), l.expiryDate(), l.unitCost()))
                .toList();
        List<StockMovement> posted = inventory.post(store, opening ? MovementType.OPENING : MovementType.ADJUSTMENT,
                "ADJUSTMENT", adj.getId(), lines);
        List<MovementRow> rows = posted.stream().map(m -> new MovementRow(m.getId(), m.getCreatedAt(), m.getType(),
                m.getVariant().getId(), m.getVariant().getSku(), m.getVariant().getProduct().getName(),
                m.getVariant().getName(), m.getBatch().getBatchNo(), m.getBatch().getExpiryDate(), m.getQtyDelta(),
                m.getBalanceAfter(), m.getRefType(), m.getRefId(), null)).toList();
        return new AdjustmentResponse(adj.getId(), adj.getReason(), adj.getNote(), adj.getCreatedAt(), rows);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
