package com.stockpilot.sales;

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
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.TenantId;

/** One item on a bill. Names, HSN and prices are copied from the catalog when the line is created. */
@Entity
@Table(name = "sales_order_lines")
public class SalesOrderLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @TenantId
    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private SalesOrder order;

    @Column(nullable = false)
    private int lineNo;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "variant_id")
    private ProductVariant variant;

    @Column(nullable = false, length = 64) private String sku;
    @Column(nullable = false, length = 200) private String productName;
    @Column(nullable = false, length = 120) private String variantName;
    @Column(length = 8) private String hsnCode;

    @Column(nullable = false) private int qty;
    @Column(nullable = false) private int qtyReturned;

    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal mrp;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal unitPrice;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal discount;
    @Column(nullable = false, precision = 5, scale = 2) private BigDecimal gstRate;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal taxableValue;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal cgst;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal sgst;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal igst;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal lineTotal;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal refundedAmount = Gst.ZERO;

    @OneToMany(mappedBy = "line", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    @BatchSize(size = 100)
    private List<LineAllocation> allocations = new ArrayList<>();

    protected SalesOrderLine() {}

    SalesOrderLine(ProductVariant variant, int qty, Gst.LineTax tax) {
        this.variant = variant;
        this.sku = variant.getSku();
        this.productName = variant.getProduct().getName();
        this.variantName = variant.getName();
        this.hsnCode = variant.getProduct().getHsnCode();
        this.qty = qty;
        this.mrp = variant.getMrp();
        this.unitPrice = variant.getSellPrice();
        this.gstRate = variant.getProduct().getGstRate();
        this.discount = tax.discount();
        this.taxableValue = tax.taxable();
        this.cgst = tax.cgst();
        this.sgst = tax.sgst();
        this.igst = tax.igst();
        this.lineTotal = tax.lineTotal();
    }

    void attachTo(SalesOrder order, int lineNo) {
        this.order = order;
        this.lineNo = lineNo;
    }

    void allocate(Batch batch, int qty) {
        allocations.add(new LineAllocation(this, batch, qty));
    }

    void addReturned(int qty, BigDecimal amount) {
        this.qtyReturned += qty;
        this.refundedAmount = refundedAmount.add(amount);
    }

    public Long getId() { return id; }
    public SalesOrder getOrder() { return order; }
    public int getLineNo() { return lineNo; }
    public ProductVariant getVariant() { return variant; }
    public String getSku() { return sku; }
    public String getProductName() { return productName; }
    public String getVariantName() { return variantName; }
    public String getHsnCode() { return hsnCode; }
    public int getQty() { return qty; }
    public int getQtyReturned() { return qtyReturned; }
    public int getReturnable() { return qty - qtyReturned; }
    public BigDecimal getMrp() { return mrp; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getGstRate() { return gstRate; }
    public BigDecimal getTaxableValue() { return taxableValue; }
    public BigDecimal getCgst() { return cgst; }
    public BigDecimal getSgst() { return sgst; }
    public BigDecimal getIgst() { return igst; }
    public BigDecimal getLineTotal() { return lineTotal; }
    public BigDecimal getRefundedAmount() { return refundedAmount; }
    public List<LineAllocation> getAllocations() { return allocations; }
}
