package com.stockpilot.purchasing;

import com.stockpilot.catalog.ProductVariant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import org.hibernate.annotations.TenantId;

@Entity
@Table(name = "purchase_order_lines")
public class PurchaseOrderLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @TenantId
    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "po_id")
    private PurchaseOrder po;

    @Column(nullable = false)
    private int lineNo;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "variant_id")
    private ProductVariant variant;

    @Column(nullable = false, length = 64) private String sku;
    @Column(nullable = false, length = 200) private String productName;
    @Column(nullable = false, length = 120) private String variantName;
    @Column(nullable = false) private int qtyOrdered;
    @Column(nullable = false) private int qtyReceived;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal unitCost;

    protected PurchaseOrderLine() {}

    PurchaseOrderLine(ProductVariant variant, int qtyOrdered, BigDecimal unitCost) {
        this.variant = variant;
        this.sku = variant.getSku();
        this.productName = variant.getProduct().getName();
        this.variantName = variant.getName();
        this.qtyOrdered = qtyOrdered;
        this.unitCost = unitCost.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    void attachTo(PurchaseOrder po, int lineNo) {
        this.po = po;
        this.lineNo = lineNo;
    }

    void addReceived(int qty) {
        this.qtyReceived += qty;
    }

    public Long getId() { return id; }
    public int getLineNo() { return lineNo; }
    public ProductVariant getVariant() { return variant; }
    public String getSku() { return sku; }
    public String getProductName() { return productName; }
    public String getVariantName() { return variantName; }
    public int getQtyOrdered() { return qtyOrdered; }
    public int getQtyReceived() { return qtyReceived; }
    public int getOutstanding() { return qtyOrdered - qtyReceived; }
    public BigDecimal getUnitCost() { return unitCost; }
    public BigDecimal getLineTotal() { return unitCost.multiply(BigDecimal.valueOf(qtyOrdered)); }
}
