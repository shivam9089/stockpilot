package com.stockpilot.sales;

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
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.BatchSize;

@Entity
@Table(name = "sales_orders")
public class SalesOrder extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id")
    private Store store;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status = OrderStatus.DRAFT;

    @Column(length = 40)
    private String invoiceNo;

    @Column(length = 120)
    private String customerName;

    @Column(length = 20)
    private String customerPhone;

    @Column(length = 15)
    private String customerGstin;

    @Column(length = 2)
    private String placeOfSupply;

    @Column(nullable = false)
    private boolean interstate;

    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal subtotal = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal discountTotal = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal cgstTotal = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal sgstTotal = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal igstTotal = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal taxTotal = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal itemsTotal = Gst.ZERO;
    @Column(nullable = false, precision = 5, scale = 2) private BigDecimal roundOff = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal grandTotal = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal amountTendered = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal changeDue = Gst.ZERO;
    @Column(nullable = false, precision = 12, scale = 2) private BigDecimal refundedTotal = Gst.ZERO;

    @Column(length = 64)
    private String idempotencyKey;

    @Column(length = 64)
    private String requestHash;

    private Instant reservedAt;
    private Instant paidAt;
    private Instant cancelledAt;

    @Column(length = 200)
    private String cancelReason;

    @Version
    private long version;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    @BatchSize(size = 50)
    private List<SalesOrderLine> lines = new ArrayList<>();

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
    @OrderBy("id")
    @BatchSize(size = 50)
    private List<Payment> payments = new ArrayList<>();

    protected SalesOrder() {}

    public SalesOrder(Store store, String idempotencyKey, String requestHash) {
        this.store = store;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
    }

    /** Every status change goes through here. */
    void moveTo(OrderStatus next, Instant at) {
        if (!status.canMoveTo(next)) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "A " + status.name().toLowerCase().replace('_', ' ')
                    + " order can't become " + next.name().toLowerCase().replace('_', ' '))
                    .with("status", status.name());
        }
        switch (next) {
            case RESERVED -> reservedAt = at;
            case PAID -> paidAt = at;
            case CANCELLED -> cancelledAt = at;
            default -> { }
        }
        status = next;
    }

    void setCustomer(String name, String phone, String gstin, String placeOfSupply, boolean interstate) {
        this.customerName = name;
        this.customerPhone = phone;
        this.customerGstin = gstin;
        this.placeOfSupply = placeOfSupply;
        this.interstate = interstate;
    }

    void addLine(SalesOrderLine line) {
        line.attachTo(this, lines.size() + 1);
        lines.add(line);
    }

    void setTotals(Gst.Totals t) {
        subtotal = t.subtotal();
        discountTotal = t.discountTotal();
        cgstTotal = t.cgst();
        sgstTotal = t.sgst();
        igstTotal = t.igst();
        taxTotal = t.taxTotal();
        itemsTotal = t.itemsTotal();
        roundOff = t.roundOff();
        grandTotal = t.grandTotal();
    }

    void recordPayment(Payment p) {
        p.attachTo(this);
        payments.add(p);
    }

    void settle(String invoiceNo, BigDecimal tendered, BigDecimal change) {
        this.invoiceNo = invoiceNo;
        this.amountTendered = tendered;
        this.changeDue = change;
    }

    void addRefund(BigDecimal amount) {
        refundedTotal = refundedTotal.add(amount);
    }

    void setCancelReason(String reason) {
        this.cancelReason = reason;
    }

    public Store getStore() { return store; }
    public OrderStatus getStatus() { return status; }
    public String getInvoiceNo() { return invoiceNo; }
    public String getCustomerName() { return customerName; }
    public String getCustomerPhone() { return customerPhone; }
    public String getCustomerGstin() { return customerGstin; }
    public String getPlaceOfSupply() { return placeOfSupply; }
    public boolean isInterstate() { return interstate; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscountTotal() { return discountTotal; }
    public BigDecimal getCgstTotal() { return cgstTotal; }
    public BigDecimal getSgstTotal() { return sgstTotal; }
    public BigDecimal getIgstTotal() { return igstTotal; }
    public BigDecimal getTaxTotal() { return taxTotal; }
    public BigDecimal getItemsTotal() { return itemsTotal; }
    public BigDecimal getRoundOff() { return roundOff; }
    public BigDecimal getGrandTotal() { return grandTotal; }
    public BigDecimal getAmountTendered() { return amountTendered; }
    public BigDecimal getChangeDue() { return changeDue; }
    public BigDecimal getRefundedTotal() { return refundedTotal; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public Instant getReservedAt() { return reservedAt; }
    public Instant getPaidAt() { return paidAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public String getCancelReason() { return cancelReason; }
    public long getVersion() { return version; }
    public List<SalesOrderLine> getLines() { return lines; }
    public List<Payment> getPayments() { return payments; }
}
