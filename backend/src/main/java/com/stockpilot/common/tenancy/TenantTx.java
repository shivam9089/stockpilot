package com.stockpilot.common.tenancy;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a transaction as a given tenant. The tenant must be set BEFORE the transaction starts,
 * because Hibernate fixes a session's tenant when the session opens.
 */
@Component
public class TenantTx {

    private final TransactionTemplate tx;

    public TenantTx(PlatformTransactionManager txManager) {
        this.tx = new TransactionTemplate(txManager);
    }

    /** Cross-tenant transaction: no org filter. Keep these few and obvious. */
    public <T> T root(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.ROOT, () -> tx.execute(status -> work.get()));
    }

    public void rootRun(Runnable work) {
        root(() -> {
            work.run();
            return null;
        });
    }

    public <T> T as(long orgId, Supplier<T> work) {
        return TenantContext.callAs(orgId, () -> tx.execute(status -> work.get()));
    }
}
