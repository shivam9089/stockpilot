package com.stockpilot.catalog;

import com.stockpilot.common.persistence.TenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "suppliers")
public class Supplier extends TenantEntity {

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 15)
    private String gstin;

    @Column(length = 20)
    private String phone;

    @Column(columnDefinition = "citext")
    private String email;

    @Column(length = 500)
    private String address;

    @Column(nullable = false)
    private int leadTimeDays = 7;

    @Column(nullable = false)
    private boolean active = true;

    protected Supplier() {}

    public Supplier(String name) {
        this.name = name;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getGstin() { return gstin; }
    public void setGstin(String gstin) { this.gstin = gstin; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public int getLeadTimeDays() { return leadTimeDays; }
    public void setLeadTimeDays(int leadTimeDays) { this.leadTimeDays = leadTimeDays; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
