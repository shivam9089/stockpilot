package com.stockpilot.transfer;

import com.stockpilot.common.activity.ActivityLog;
import com.stockpilot.common.web.Nullable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class TransferDtos {

    private TransferDtos() {}

    public record TransferLineRequest(@NotNull Long variantId, @NotNull @Min(1) @Max(1_000_000) Integer qty) {}

    public record TransferRequest(
            @NotNull Long fromStoreId,
            @NotNull Long toStoreId,
            @Size(max = 500) String note,
            @NotEmpty @Size(max = 300) List<@Valid TransferLineRequest> lines) {}

    /** Per line: how many actually leave (dispatch) or arrive (receive). Lines left out: all of them. */
    public record LineQty(@NotNull Long lineId, @NotNull @Min(0) @Max(1_000_000) Integer qty) {}

    public record QtyRequest(@Size(max = 300) List<@Valid LineQty> lines, @Size(max = 200) String note) {}

    public enum Action { APPROVE, REJECT, DISPATCH, RECEIVE, CANCEL }

    public record TransferStore(long id, String code, String name) {}

    public record BatchDto(String batchNo, @Nullable LocalDate expiryDate, BigDecimal unitCost, int qtySent, int qtyReceived) {}

    public record TransferLineDto(long id, int lineNo, long variantId, String sku, String productName, String variantName,
            int qtyRequested, int qtySent, int qtyReceived, int shortfall, List<BatchDto> batches) {}

    /** {@code actions}: what the signed-in user may do next, so the UI shows only those buttons. */
    public record TransferDetail(long id, String number, TransferStatus status, TransferStore from, TransferStore to,
            @Nullable String note, Instant createdAt, @Nullable Instant approvedAt, @Nullable Instant dispatchedAt,
            @Nullable Instant receivedAt, @Nullable String closedReason, long version, List<TransferLineDto> lines,
            List<Action> actions, List<ActivityLog.Entry> activity) {}

    public record TransferRow(long id, String number, TransferStatus status, TransferStore from, TransferStore to, long lineCount,
            long qtyRequested, long qtySent, long qtyReceived, Instant createdAt, @Nullable String createdByName) {}
}
