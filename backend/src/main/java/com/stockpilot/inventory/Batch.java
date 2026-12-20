package com.stockpilot.inventory;

import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.store.Store;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.UpdateTimestamp;

/** A lot of one variant in one store, with its own expiry and cost. Untracked products use batch "-". */
@Entity
@Table(name = "batches")
@BatchSize(size = 50) // order lines show their batches: load the proxies 50 at a time, not one by one
public class Batch {

    public static final String NO_BATCH = "-";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @TenantId
    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id")
    private Store store;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "variant_id")
    private ProductVariant variant;

    @Column(nullable = false, length = 40)
    private String batchNo;

    private LocalDate expiryDate;

    @Column(nullable = false)
    private int qtyOnHand;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal costPrice;

    @Version
    private long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;

    protected Batch() {}

    Batch(Store store, ProductVariant variant, String batchNo, LocalDate expiryDate, BigDecimal costPrice) {
        this.store = store;
        this.variant = variant;
        this.batchNo = batchNo;
        this.expiryDate = expiryDate;
        this.costPrice = costPrice;
    }

    public Long getId() { return id; }
    public Store getStore() { return store; }
    public ProductVariant getVariant() { return variant; }
    public String getBatchNo() { return batchNo; }
    public LocalDate getExpiryDate() { return expiryDate; }
    public int getQtyOnHand() { return qtyOnHand; }
    public BigDecimal getCostPrice() { return costPrice; }

    void addQty(int delta) {
        this.qtyOnHand += delta;
    }
}
