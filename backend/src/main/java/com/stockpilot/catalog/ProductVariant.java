package com.stockpilot.catalog;

import com.stockpilot.common.persistence.TenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import org.hibernate.envers.Audited;

/** A pack size of a product ("Strip of 10"): has its own SKU, barcode, prices and stock. */
@Entity
@Table(name = "product_variants")
@Audited
public class ProductVariant extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id")
    private Product product;

    @Column(nullable = false, columnDefinition = "citext")
    private String sku;

    @Column(length = 32)
    private String barcode;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal mrp;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal sellPrice;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal costPrice;

    @Column(nullable = false)
    private int reorderLevel;

    @Column(nullable = false)
    private int reorderQty;

    @Column(nullable = false)
    private boolean active = true;

    @Version
    private long version;

    protected ProductVariant() {}

    public ProductVariant(String sku, String name, BigDecimal mrp, BigDecimal sellPrice, BigDecimal costPrice) {
        this.sku = sku;
        this.name = name;
        this.mrp = mrp;
        this.sellPrice = sellPrice;
        this.costPrice = costPrice;
    }

    public Product getProduct() { return product; }
    void setProduct(Product product) { this.product = product; }
    public String getSku() { return sku; }
    public void setSku(String sku) { this.sku = sku; }
    public String getBarcode() { return barcode; }
    public void setBarcode(String barcode) { this.barcode = barcode; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public BigDecimal getMrp() { return mrp; }
    public void setMrp(BigDecimal mrp) { this.mrp = mrp; }
    public BigDecimal getSellPrice() { return sellPrice; }
    public void setSellPrice(BigDecimal sellPrice) { this.sellPrice = sellPrice; }
    public BigDecimal getCostPrice() { return costPrice; }
    public void setCostPrice(BigDecimal costPrice) { this.costPrice = costPrice; }
    public int getReorderLevel() { return reorderLevel; }
    public void setReorderLevel(int reorderLevel) { this.reorderLevel = reorderLevel; }
    public int getReorderQty() { return reorderQty; }
    public void setReorderQty(int reorderQty) { this.reorderQty = reorderQty; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public long getVersion() { return version; }

    /** "Paracetamol 500mg Strip of 10": what a cashier or an error message calls it. Loads the product. */
    public String displayName() {
        return product.getName() + " " + name;
    }
}
