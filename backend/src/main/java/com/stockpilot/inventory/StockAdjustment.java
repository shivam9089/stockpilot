package com.stockpilot.inventory;

import com.stockpilot.common.persistence.TenantEntity;
import com.stockpilot.store.Store;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Header for a manual stock change; its lines are ledger movements with ref ADJUSTMENT/id. */
@Entity
@Table(name = "stock_adjustments")
public class StockAdjustment extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id")
    private Store store;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private AdjustmentReason reason;

    @Column(length = 500)
    private String note;

    protected StockAdjustment() {}

    public StockAdjustment(Store store, AdjustmentReason reason, String note) {
        this.store = store;
        this.reason = reason;
        this.note = note;
    }

    public AdjustmentReason getReason() { return reason; }
    public String getNote() { return note; }
}
