package com.stockpilot.transfer;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.persistence.TenantEntity;
import com.stockpilot.store.Store;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.BatchSize;

@Entity
@Table(name = "stock_transfers")
public class StockTransfer extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "from_store_id")
    private Store fromStore;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "to_store_id")
    private Store toStore;

    @Column(nullable = false, length = 40)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransferStatus status = TransferStatus.REQUESTED;

    @Column(length = 500)
    private String note;

    private Instant approvedAt;
    private Instant dispatchedAt;
    private Instant receivedAt;

    @Column(length = 200)
    private String closedReason;

    @Version
    private long version;

    @OneToMany(mappedBy = "transfer", cascade = CascadeType.ALL)
    @OrderBy("lineNo")
    @BatchSize(size = 50)
    private List<StockTransferLine> lines = new ArrayList<>();

    protected StockTransfer() {}

    StockTransfer(Store fromStore, Store toStore, String number, String note) {
        this.fromStore = fromStore;
        this.toStore = toStore;
        this.number = number;
        this.note = note;
    }

    void moveTo(TransferStatus next, Instant at) {
        if (!status.canMoveTo(next)) throw ApiException.invalidTransition("transfer", status, next);
        switch (next) {
            case APPROVED -> approvedAt = at;
            case IN_TRANSIT -> dispatchedAt = at;
            case RECEIVED -> receivedAt = at;
            default -> { }
        }
        status = next;
    }

    void addLine(StockTransferLine line) {
        line.attachTo(this, lines.size() + 1);
        lines.add(line);
    }

    void setClosedReason(String reason) { this.closedReason = reason; }

    public Store getFromStore() { return fromStore; }
    public Store getToStore() { return toStore; }
    public String getNumber() { return number; }
    public TransferStatus getStatus() { return status; }
    public String getNote() { return note; }
    public Instant getApprovedAt() { return approvedAt; }
    public Instant getDispatchedAt() { return dispatchedAt; }
    public Instant getReceivedAt() { return receivedAt; }
    public String getClosedReason() { return closedReason; }
    public long getVersion() { return version; }
    public List<StockTransferLine> getLines() { return lines; }
}
