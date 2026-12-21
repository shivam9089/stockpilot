package com.stockpilot.sales;

import com.stockpilot.inventory.Batch;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.TenantId;

/** How many units of a line came out of which batch (FEFO), so returns can go back where they came from. */
@Entity
@Table(name = "sales_line_allocations")
public class LineAllocation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @TenantId
    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "line_id")
    private SalesOrderLine line;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id")
    private Batch batch;

    @Column(nullable = false)
    private int qty;

    @Column(nullable = false)
    private int qtyReturned;

    protected LineAllocation() {}

    LineAllocation(SalesOrderLine line, Batch batch, int qty) {
        this.line = line;
        this.batch = batch;
        this.qty = qty;
    }

    void addReturned(int qty) {
        this.qtyReturned += qty;
    }

    public Long getId() { return id; }
    public Batch getBatch() { return batch; }
    public int getQty() { return qty; }
    public int getQtyReturned() { return qtyReturned; }
    public int getReturnable() { return qty - qtyReturned; }
}
