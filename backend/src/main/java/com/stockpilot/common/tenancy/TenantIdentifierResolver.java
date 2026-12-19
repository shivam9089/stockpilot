package com.stockpilot.common.tenancy;

import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.stereotype.Component;

@Component
public class TenantIdentifierResolver implements CurrentTenantIdentifierResolver<Long> {

    @Override
    public Long resolveCurrentTenantIdentifier() {
        return TenantContext.current();
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return false;
    }

    /** Root sessions see every tenant, and may insert rows with an explicitly assigned org id. */
    @Override
    public boolean isRoot(Long tenantId) {
        return tenantId != null && tenantId == TenantContext.ROOT;
    }
}
