package com.stockpilot.invite;

import com.stockpilot.common.persistence.TenantEntity;
import com.stockpilot.store.Store;
import com.stockpilot.user.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "invites")
public class Invite extends TenantEntity {

    @Column(nullable = false, columnDefinition = "citext")
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Role role;

    @Column(nullable = false, length = 64)
    private String tokenHash;

    @Column(nullable = false)
    private Instant expiresAt;

    private Instant acceptedAt;

    private Instant revokedAt;

    @ManyToMany
    @JoinTable(name = "invite_stores",
            joinColumns = @JoinColumn(name = "invite_id"),
            inverseJoinColumns = @JoinColumn(name = "store_id"))
    private Set<Store> stores = new HashSet<>();

    protected Invite() {}

    public Invite(String email, Role role, String tokenHash, Instant expiresAt, Set<Store> stores) {
        this.email = email;
        this.role = role;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.stores.addAll(stores);
    }

    public String getEmail() { return email; }
    public Role getRole() { return role; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public Set<Store> getStores() { return stores; }

    public boolean isPending(Instant now) {
        return acceptedAt == null && revokedAt == null && expiresAt.isAfter(now);
    }

    public void accept(Instant now) { this.acceptedAt = now; }

    public void revoke(Instant now) { this.revokedAt = now; }
}
