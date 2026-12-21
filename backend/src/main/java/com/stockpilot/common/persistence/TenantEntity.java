package com.stockpilot.common.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.annotations.TenantId;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * Base for everything an organization owns. {@code @TenantId} makes Hibernate fill org_id on
 * insert and add {@code org_id = :tenant} to every HQL/Criteria query and entity load.
 * NOTE: native SQL queries are NOT filtered. Add the org_id condition yourself there.
 */
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class TenantEntity extends BaseEntity {

    @TenantId
    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @CreatedBy
    @Column(updatable = false)
    private Long createdBy;

    @LastModifiedBy
    private Long updatedBy;

    public Long getOrgId() {
        return orgId;
    }

    /** Only for root (cross-tenant) transactions, e.g. creating a brand-new organization's data. */
    protected void assignOrg(Long orgId) {
        this.orgId = orgId;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public Long getUpdatedBy() {
        return updatedBy;
    }
}
