package com.stockpilot.catalog;

import com.stockpilot.common.persistence.TenantEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.envers.Audited;
import org.hibernate.envers.NotAudited;
import org.hibernate.envers.RelationTargetAuditMode;

/**
 * A sellable item (e.g. "Paracetamol 500mg Tablets"). Stock and prices live on its variants
 * (pack sizes). Audited by Envers: every change is kept in products_aud with who made it.
 */
@Entity
@Table(name = "products")
@Audited
public class Product extends TenantEntity {

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 120)
    private String brand;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    @Audited(targetAuditMode = RelationTargetAuditMode.NOT_AUDITED)
    private Category category;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplier_id")
    @Audited(targetAuditMode = RelationTargetAuditMode.NOT_AUDITED)
    private Supplier supplier;

    @Column(length = 8)
    private String hsnCode;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal gstRate;

    @Column(nullable = false, length = 10)
    private String unit = "PCS";

    @Column(nullable = false)
    private boolean tracksExpiry;

    @Column(nullable = false)
    private boolean active = true;

    /** Optimistic lock: two managers editing the same product can't silently overwrite each other. */
    @Version
    private long version;

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL)
    @OrderBy("id")
    @NotAudited
    private List<ProductVariant> variants = new ArrayList<>();

    protected Product() {}

    public Product(String name, BigDecimal gstRate) {
        this.name = name;
        this.gstRate = gstRate;
    }

    public ProductVariant addVariant(ProductVariant variant) {
        variant.setProduct(this);
        variants.add(variant);
        return variant;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getBrand() { return brand; }
    public void setBrand(String brand) { this.brand = brand; }
    public Category getCategory() { return category; }
    public void setCategory(Category category) { this.category = category; }
    public Supplier getSupplier() { return supplier; }
    public void setSupplier(Supplier supplier) { this.supplier = supplier; }
    public String getHsnCode() { return hsnCode; }
    public void setHsnCode(String hsnCode) { this.hsnCode = hsnCode; }
    public BigDecimal getGstRate() { return gstRate; }
    public void setGstRate(BigDecimal gstRate) { this.gstRate = gstRate; }
    public String getUnit() { return unit; }
    public void setUnit(String unit) { this.unit = unit; }
    public boolean isTracksExpiry() { return tracksExpiry; }
    public void setTracksExpiry(boolean tracksExpiry) { this.tracksExpiry = tracksExpiry; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public long getVersion() { return version; }
    public List<ProductVariant> getVariants() { return variants; }
}
