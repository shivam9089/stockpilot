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
import java.time.Instant;
import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * Cached balance for one variant in one store: on_hand always equals the sum of its ledger rows
 * (and of its batches). reserved = held by open orders; available = on_hand - reserved.
 */
@Entity
@Table(name = "stock_levels")
public class StockLevel {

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

    @Column(nullable = false)
    private int onHand;

    @Column(nullable = false)
    private int reserved;

    @Version
    private long version;

    @UpdateTimestamp
    @Column(nullable = false)
    private Instant updatedAt;

    protected StockLevel() {}

    public Long getId() { return id; }
    public Store getStore() { return store; }
    public ProductVariant getVariant() { return variant; }
    public int getOnHand() { return onHand; }
    public int getReserved() { return reserved; }
    public int getAvailable() { return onHand - reserved; }
    public long getVersion() { return version; }

    void addOnHand(int delta) {
        this.onHand += delta;
    }

    /** Optimistic and pessimistic reservation strategies; the caller has checked availability. */
    void addReserved(int delta) {
        this.reserved += delta;
    }
}
