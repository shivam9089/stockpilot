package com.stockpilot.inventory;

import com.stockpilot.common.web.Nullable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class InventoryDtos {

    private InventoryDtos() {}

    public record StockRow(long variantId, String sku, String variantName, long productId, String productName,
            @Nullable String brand, @Nullable String category, String unit, boolean tracksExpiry, boolean stocked, int onHand, int reserved, int available,
            int reorderLevel, boolean lowStock, @Nullable LocalDate nextExpiry, BigDecimal sellPrice, BigDecimal costPrice) {}

    public record StockSummary(long activeVariants, long unitsOnHand, BigDecimal stockValue, long lowStock,
            long expiringSoon, long expired, LocalDate today) {}

    public record BatchRow(long id, String batchNo, @Nullable LocalDate expiryDate, int qtyOnHand, BigDecimal costPrice,
            boolean expired) {}

    public record MovementRow(long id, Instant createdAt, MovementType type, long variantId, String sku,
            String productName, String variantName, String batchNo, @Nullable LocalDate expiryDate, int qtyDelta,
            int balanceAfter, @Nullable String refType, @Nullable Long refId, @Nullable String createdByName) {}

    public record StockDetail(StockRow item, List<BatchRow> batches, List<MovementRow> recentMovements) {}

    public record StoreStock(long storeId, String storeCode, String storeName, int onHand, int reserved, int available,
            @Nullable LocalDate nextExpiry) {}

    public record AdjustmentLine(
            @NotNull Long variantId,
            @NotNull @Min(-1_000_000) @Max(1_000_000) Integer qtyDelta,
            Long batchId,
            @Pattern(regexp = "^[A-Za-z0-9/._-]{1,40}$", message = "1-40 letters, digits or / . _ -") String batchNo,
            LocalDate expiryDate,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitCost) {}

    public record AdjustmentRequest(
            @NotNull AdjustmentReason reason,
            @Size(max = 500) String note,
            @NotEmpty @Size(max = 500) List<@Valid AdjustmentLine> lines) {}

    public record AdjustmentResponse(long id, AdjustmentReason reason, @Nullable String note, Instant createdAt,
            List<MovementRow> movements) {}
}
