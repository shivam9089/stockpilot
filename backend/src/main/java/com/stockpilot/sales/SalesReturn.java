package com.stockpilot.sales;

import com.stockpilot.common.persistence.TenantEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

/** Goods coming back on a paid order: restocked into the batches they left, money refunded. */
@Entity
@Table(name = "sales_returns")
public class SalesReturn extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private SalesOrder order;

    @Column(length = 200)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PaymentMethod refundMethod;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal refundTotal = Gst.ZERO;

    @OneToMany(mappedBy = "salesReturn", cascade = CascadeType.ALL)
    @BatchSize(size = 50)
    private List<Line> lines = new ArrayList<>();

    protected SalesReturn() {}

    SalesReturn(SalesOrder order, String reason, PaymentMethod refundMethod) {
        this.order = order;
        this.reason = reason;
        this.refundMethod = refundMethod;
    }

    void addLine(SalesOrderLine orderLine, int qty, BigDecimal amount) {
        lines.add(new Line(this, orderLine, qty, amount));
        refundTotal = refundTotal.add(amount);
    }

    public SalesOrder getOrder() { return order; }
    public String getReason() { return reason; }
    public PaymentMethod getRefundMethod() { return refundMethod; }
    public BigDecimal getRefundTotal() { return refundTotal; }
    public List<Line> getLines() { return lines; }

    @Entity(name = "SalesReturnLine")
    @Table(name = "sales_return_lines")
    public static class Line {

        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        @TenantId
        @Column(name = "org_id", nullable = false, updatable = false)
        private Long orgId;

        @ManyToOne(fetch = FetchType.LAZY, optional = false)
        @JoinColumn(name = "return_id")
        private SalesReturn salesReturn;

        @ManyToOne(fetch = FetchType.LAZY, optional = false)
        @JoinColumn(name = "order_line_id")
        private SalesOrderLine orderLine;

        @Column(nullable = false)
        private int qty;

        @Column(nullable = false, precision = 12, scale = 2)
        private BigDecimal amount;

        protected Line() {}

        Line(SalesReturn salesReturn, SalesOrderLine orderLine, int qty, BigDecimal amount) {
            this.salesReturn = salesReturn;
            this.orderLine = orderLine;
            this.qty = qty;
            this.amount = amount;
        }

        public SalesOrderLine getOrderLine() { return orderLine; }
        public int getQty() { return qty; }
        public BigDecimal getAmount() { return amount; }
    }
}
