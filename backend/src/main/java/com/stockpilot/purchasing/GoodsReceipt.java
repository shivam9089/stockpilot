package com.stockpilot.purchasing;

import com.stockpilot.common.persistence.TenantEntity;
import com.stockpilot.inventory.Batch;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.TenantId;

/** One delivery against a PO. Each line is a quantity of one PO line into one batch. */
@Entity
@Table(name = "goods_receipts")
public class GoodsReceipt extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "po_id")
    private PurchaseOrder po;

    @Column(length = 40)
    private String supplierInvoiceNo;

    @Column(length = 500)
    private String note;

    @OneToMany(mappedBy = "receipt", cascade = CascadeType.ALL)
    @BatchSize(size = 50)
    private List<Line> lines = new ArrayList<>();

    protected GoodsReceipt() {}

    GoodsReceipt(PurchaseOrder po, String supplierInvoiceNo, String note) {
        this.po = po;
        this.supplierInvoiceNo = supplierInvoiceNo;
        this.note = note;
    }

    void addLine(PurchaseOrderLine poLine, Batch batch, int qty, BigDecimal unitCost) {
        lines.add(new Line(this, poLine, batch, qty, unitCost));
    }

    public PurchaseOrder getPo() { return po; }
    public String getSupplierInvoiceNo() { return supplierInvoiceNo; }
    public String getNote() { return note; }
    public List<Line> getLines() { return lines; }

    @Entity(name = "GoodsReceiptLine")
    @Table(name = "goods_receipt_lines")
    public static class Line {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        @TenantId
        @Column(name = "org_id", nullable = false, updatable = false)
        private Long orgId;

        @ManyToOne(fetch = FetchType.LAZY, optional = false)
        @JoinColumn(name = "receipt_id")
        private GoodsReceipt receipt;

        @ManyToOne(fetch = FetchType.LAZY, optional = false)
        @JoinColumn(name = "po_line_id")
        private PurchaseOrderLine poLine;

        @ManyToOne(fetch = FetchType.LAZY, optional = false)
        @JoinColumn(name = "batch_id")
        private Batch batch;

        @Column(nullable = false)
        private int qty;

        @Column(nullable = false, precision = 12, scale = 2)
        private BigDecimal unitCost;

        protected Line() {}

        Line(GoodsReceipt receipt, PurchaseOrderLine poLine, Batch batch, int qty, BigDecimal unitCost) {
            this.receipt = receipt;
            this.poLine = poLine;
            this.batch = batch;
            this.qty = qty;
            this.unitCost = unitCost;
        }

        public PurchaseOrderLine getPoLine() { return poLine; }
        public Batch getBatch() { return batch; }
        public int getQty() { return qty; }
        public BigDecimal getUnitCost() { return unitCost; }
    }
}
