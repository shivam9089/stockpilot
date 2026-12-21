package com.stockpilot.inventory;

import com.stockpilot.catalog.ProductVariant;
import com.stockpilot.store.Store;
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
import java.time.Instant;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.TenantId;

/**
 * One ledger line. @Immutable (Hibernate never issues an UPDATE) and a DB trigger rejects
 * updates too: mistakes are fixed with a new, correcting movement, never by editing history.
 */
@Entity
@Immutable
@Table(name = "stock_movements")
public class StockMovement {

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

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id")
    private Batch batch;

    @Column(nullable = false)
    private int qtyDelta;

    @Column(nullable = false)
    private int balanceAfter;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private MovementType type;

    @Column(length = 24)
    private String refType;

    private Long refId;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Long createdBy;

    protected StockMovement() {}

    StockMovement(Store store, ProductVariant variant, Batch batch, int qtyDelta, int balanceAfter, MovementType type,
            String refType, Long refId, Long createdBy) {
        this.store = store;
        this.variant = variant;
        this.batch = batch;
        this.qtyDelta = qtyDelta;
        this.balanceAfter = balanceAfter;
        this.type = type;
        this.refType = refType;
        this.refId = refId;
        this.createdBy = createdBy;
    }

    public Long getId() { return id; }
    public ProductVariant getVariant() { return variant; }
    public Batch getBatch() { return batch; }
    public int getQtyDelta() { return qtyDelta; }
    public int getBalanceAfter() { return balanceAfter; }
    public MovementType getType() { return type; }
    public String getRefType() { return refType; }
    public Long getRefId() { return refId; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getCreatedBy() { return createdBy; }
}
