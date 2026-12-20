package com.stockpilot.sales;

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
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.TenantId;

/** Money in (PAYMENT) or back out (REFUND). Cash rows hold what was kept, i.e. tendered minus change. */
@Entity
@Table(name = "payments")
public class Payment {

    public enum Kind { PAYMENT, REFUND }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @TenantId
    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private SalesOrder order;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Kind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PaymentMethod method;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(length = 64)
    private String reference;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(updatable = false)
    private Long createdBy;

    protected Payment() {}

    Payment(Kind kind, PaymentMethod method, BigDecimal amount, String reference, Long createdBy) {
        this.kind = kind;
        this.method = method;
        this.amount = amount;
        this.reference = reference;
        this.createdBy = createdBy;
    }

    void attachTo(SalesOrder order) {
        this.order = order;
    }

    public Long getId() { return id; }
    public Kind getKind() { return kind; }
    public PaymentMethod getMethod() { return method; }
    public BigDecimal getAmount() { return amount; }
    public String getReference() { return reference; }
    public Instant getCreatedAt() { return createdAt; }
}
