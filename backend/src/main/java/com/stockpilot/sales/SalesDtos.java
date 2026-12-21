package com.stockpilot.sales;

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

public final class SalesDtos {

    private SalesDtos() {}

    // ---- requests ----

    public record CustomerRequest(
            @Size(max = 120) String name,
            @Pattern(regexp = "^[0-9+ -]{6,20}$", message = "6-20 digits") String phone,
            @Pattern(regexp = "^[0-9]{2}[0-9A-Z]{13}$", message = "must be a 15-character GSTIN") String gstin) {}

    public record LineRequest(
            @NotNull Long variantId,
            @NotNull @Min(1) @Max(10_000) Integer qty,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal discount) {}

    public record PaymentRequest(
            @NotNull PaymentMethod method,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
            @Size(max = 64) String reference) {}

    /** POS shortcut: create, reserve and pay in one transaction. Send an Idempotency-Key header. */
    public record CheckoutRequest(
            @Valid CustomerRequest customer,
            @NotEmpty @Size(max = 200) List<@Valid LineRequest> lines,
            @NotNull @Size(max = 5) List<@Valid PaymentRequest> payments) {}

    /** A bill that isn't paid yet. hold = reserve the stock now (customer will be back), else a plain draft. */
    public record CreateOrderRequest(
            @Valid CustomerRequest customer,
            @NotEmpty @Size(max = 200) List<@Valid LineRequest> lines,
            Boolean hold) {}

    public record PayRequest(@NotNull @Size(max = 5) List<@Valid PaymentRequest> payments) {}

    public record CancelRequest(@Size(max = 200) String reason) {}

    public record ReturnLineRequest(@NotNull Long lineId, @NotNull @Min(1) @Max(10_000) Integer qty) {}

    public record ReturnRequest(
            @NotEmpty @Size(max = 200) List<@Valid ReturnLineRequest> lines,
            @NotNull PaymentMethod refundMethod,
            @Size(max = 200) String reason) {}

    // ---- responses ----

    public record AllocationDto(long batchId, String batchNo, @Nullable LocalDate expiryDate, int qty, int qtyReturned) {}

    public record OrderLineDto(long id, int lineNo, long variantId, String sku, String productName, String variantName,
            @Nullable String hsnCode, int qty, int qtyReturned, BigDecimal mrp, BigDecimal unitPrice, BigDecimal discount,
            BigDecimal gstRate, BigDecimal taxableValue, BigDecimal cgst, BigDecimal sgst, BigDecimal igst,
            BigDecimal lineTotal, BigDecimal refundedAmount, List<AllocationDto> allocations) {}

    public record PaymentDto(long id, Payment.Kind kind, PaymentMethod method, BigDecimal amount,
            @Nullable String reference, Instant createdAt) {}

    public record ReturnLineDto(long orderLineId, int qty, BigDecimal amount) {}

    public record ReturnDto(long id, Instant createdAt, @Nullable String reason, PaymentMethod refundMethod,
            BigDecimal refundTotal, List<ReturnLineDto> lines) {}

    public record OrderDetail(long id, long storeId, String storeName, OrderStatus status, @Nullable String invoiceNo,
            @Nullable String customerName, @Nullable String customerPhone, @Nullable String customerGstin,
            @Nullable String placeOfSupply, boolean interstate,
            BigDecimal subtotal, BigDecimal discountTotal, BigDecimal cgstTotal, BigDecimal sgstTotal,
            BigDecimal igstTotal, BigDecimal taxTotal, BigDecimal itemsTotal, BigDecimal roundOff, BigDecimal grandTotal,
            BigDecimal amountTendered, BigDecimal changeDue, BigDecimal refundedTotal,
            Instant createdAt, @Nullable Instant reservedAt, @Nullable Instant reservedUntil, @Nullable Instant paidAt,
            @Nullable Instant cancelledAt, @Nullable String cancelReason, @Nullable String createdByName, long version,
            List<OrderLineDto> lines, List<PaymentDto> payments, List<ReturnDto> returns,
            List<com.stockpilot.common.activity.ActivityLog.Entry> activity) {}

    public record OrderRow(long id, @Nullable String invoiceNo, OrderStatus status, @Nullable String customerName,
            @Nullable String customerPhone, long itemCount, BigDecimal grandTotal, BigDecimal refundedTotal,
            Instant createdAt, @Nullable Instant paidAt, @Nullable String createdByName) {}

    public record SalesSummary(LocalDate day, long orders, BigDecimal gross, BigDecimal refunds, BigDecimal net,
            BigDecimal cash, BigDecimal upi, BigDecimal card, long heldOrders) {}
}
