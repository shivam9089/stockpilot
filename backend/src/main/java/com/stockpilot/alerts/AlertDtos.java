package com.stockpilot.alerts;

import com.stockpilot.common.web.Nullable;
import java.time.Instant;
import java.time.LocalDate;

public final class AlertDtos {

    private AlertDtos() {}

    public enum Status { OPEN, RESOLVED }

    public record AlertRow(long id, AlertType type, Status status, long variantId, String sku, String productName,
            String variantName, @Nullable String batchNo, @Nullable LocalDate expiryDate, String message,
            Instant createdAt, @Nullable Instant resolvedAt, @Nullable String resolvedByName, @Nullable String resolution) {}

    public record AlertSummary(long open, long lowStock, long nearExpiry, long expired, long ledgerMismatch) {}
}
