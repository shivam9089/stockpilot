package com.stockpilot.store;

import com.stockpilot.common.persistence.TenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "stores")
public class Store extends TenantEntity {

    @Column(nullable = false, length = 20)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private StoreType type;

    @Column(length = 500)
    private String address;

    @Column(length = 15)
    private String gstin;

    @Column(nullable = false)
    private boolean active = true;

    protected Store() {}

    public Store(String code, String name, StoreType type) {
        this.code = code;
        this.name = name;
        this.type = type;
    }

    /** First store of a brand-new organization, created in a root transaction. */
    public static Store firstStoreOf(Long orgId, String name) {
        Store store = new Store("MAIN", name, StoreType.OUTLET);
        store.assignOrg(orgId);
        return store;
    }

    public String getCode() { return code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public StoreType getType() { return type; }
    public void setType(StoreType type) { this.type = type; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getGstin() { return gstin; }
    public void setGstin(String gstin) { this.gstin = gstin; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
