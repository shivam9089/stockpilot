package com.stockpilot.common.audit;

import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.tenancy.TenantContext;
import org.hibernate.envers.RevisionListener;

public class AuditRevisionListener implements RevisionListener {

    @Override
    public void newRevision(Object revisionEntity) {
        AuditRevision rev = (AuditRevision) revisionEntity;
        AuthUser user = CurrentUser.orNull();
        if (user != null) {
            rev.setUserId(user.userId());
            rev.setOrgId(user.orgId());
        } else if (TenantContext.current() > 0) {
            rev.setOrgId(TenantContext.current());
        }
    }
}
