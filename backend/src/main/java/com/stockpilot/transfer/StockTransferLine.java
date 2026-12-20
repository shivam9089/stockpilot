package com.stockpilot.transfer;

import com.stockpilot.catalog.ProductVariant;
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
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.TenantId;

@Entity
@Table(name = "stock_transfer_lines")
public class StockTransferLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @TenantId
    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_id")
    private StockTransfer transfer;

    @Column(nullable = false)
    private int lineNo;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "variant_id")
    private ProductVariant variant;

    @Column(nullable = false, length = 64) private String sku;
    @Column(nullable = false, length = 200) private String productName;
    @Column(nullable = false, length = 120) private String variantName;
    @Column(nullable = false) private int qtyRequested;
    @Column(nullable = false) private int qtySent;
    @Column(nullable = false) private int qtyReceived;

    @OneToMany(mappedBy = "line", cascade = CascadeType.ALL)
    @OrderBy("id")
    @BatchSize(size = 100)
    private List<TransferBatch> batches = new ArrayList<>();

    protected StockTransferLine() {}

    StockTransferLine(ProductVariant variant, int qtyRequested) {
        this.variant = variant;
        this.sku = variant.getSku();
        this.productName = variant.getProduct().getName();
        this.variantName = variant.getName();
        this.qtyRequested = qtyRequested;
    }

    void attachTo(StockTransfer transfer, int lineNo) {
        this.transfer = transfer;
        this.lineNo = lineNo;
    }

    void sent(Batch source, int qty) {
        batches.add(new TransferBatch(this, source, qty));
        qtySent += qty;
    }

    void received(int qty) {
        qtyReceived += qty;
    }

    public Long getId() { return id; }
    public int getLineNo() { return lineNo; }
    public ProductVariant getVariant() { return variant; }
    public String getSku() { return sku; }
    public String getProductName() { return productName; }
    public String getVariantName() { return variantName; }
    public int getQtyRequested() { return qtyRequested; }
    public int getQtySent() { return qtySent; }
    public int getQtyReceived() { return qtyReceived; }
    public List<TransferBatch> getBatches() { return batches; }

    /** A batch in transit: copied from the source batch so the destination gets the same lot and expiry. */
    @Entity
    @Table(name = "stock_transfer_batches")
    public static class TransferBatch {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        @TenantId
        @Column(name = "org_id", nullable = false, updatable = false)
        private Long orgId;

        @ManyToOne(fetch = FetchType.LAZY, optional = false)
        @JoinColumn(name = "line_id")
        private StockTransferLine line;

        @ManyToOne(fetch = FetchType.LAZY, optional = false)
        @JoinColumn(name = "source_batch_id")
        private Batch sourceBatch;

        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "dest_batch_id")
        private Batch destBatch;

        @Column(nullable = false, length = 40) private String batchNo;
        private LocalDate expiryDate;
        @Column(nullable = false, precision = 12, scale = 2) private BigDecimal unitCost;
        @Column(nullable = false) private int qtySent;
        @Column(nullable = false) private int qtyReceived;

        protected TransferBatch() {}

        TransferBatch(StockTransferLine line, Batch source, int qty) {
            this.line = line;
            this.sourceBatch = source;
            this.batchNo = source.getBatchNo();
            this.expiryDate = source.getExpiryDate();
            this.unitCost = source.getCostPrice();
            this.qtySent = qty;
        }

        void received(Batch dest, int qty) {
            this.destBatch = dest;
            this.qtyReceived = qty;
        }

        public String getBatchNo() { return batchNo; }
        public LocalDate getExpiryDate() { return expiryDate; }
        public BigDecimal getUnitCost() { return unitCost; }
        public int getQtySent() { return qtySent; }
        public int getQtyReceived() { return qtyReceived; }
    }
}
