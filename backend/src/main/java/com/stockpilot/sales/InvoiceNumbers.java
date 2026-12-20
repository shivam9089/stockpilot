package com.stockpilot.sales;

import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.store.Store;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.LocalDate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gapless invoice numbers per store and financial year, e.g. MAIN/2627/00042. A database sequence
 * would leave gaps on rollback, which GST rules don't allow. The counter row stays locked until the
 * sale commits, so only one payment per store numbers at a time: that's why it is the last step.
 */
@Component
public class InvoiceNumbers {

    @PersistenceContext
    private EntityManager em;

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(Store store, LocalDate today) {
        String fy = financialYear(today);
        Number n = (Number) em.createNativeQuery("""
                insert into document_counters (org_id, store_id, kind, period, last_value)
                values (:org, :store, 'INVOICE', :fy, 1)
                on conflict (store_id, kind, period) do update set last_value = document_counters.last_value + 1
                returning last_value
                """)
                .setParameter("org", TenantContext.current())
                .setParameter("store", store.getId())
                .setParameter("fy", fy)
                .getSingleResult();
        return "%s/%s/%05d".formatted(store.getCode(), fy, n.longValue());
    }

    /** Indian financial year, April to March: 2026-12-20 → "2627". */
    static String financialYear(LocalDate d) {
        int start = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        return "%02d%02d".formatted(start % 100, (start + 1) % 100);
    }
}
