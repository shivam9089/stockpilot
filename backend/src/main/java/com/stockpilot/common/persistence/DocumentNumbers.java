package com.stockpilot.common.persistence;

import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.store.Store;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.LocalDate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gapless document numbers per store, kind and financial year: MAIN/2627/00042 (invoice),
 * PO/MAIN/2627/0007, TR/MAIN/2627/0003. A database sequence would leave gaps on rollback, which GST
 * rules don't allow for invoices. The counter row stays locked until the transaction ends, so
 * callers take the number as late as they can.
 */
@Component
public class DocumentNumbers {

    public enum Kind {
        INVOICE("", 5), PURCHASE_ORDER("PO/", 4), TRANSFER("TR/", 4);

        final String prefix;
        final int digits;

        Kind(String prefix, int digits) {
            this.prefix = prefix;
            this.digits = digits;
        }
    }

    @PersistenceContext
    private EntityManager em;

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(Store store, Kind kind, LocalDate today) {
        String fy = financialYear(today);
        Number n = (Number) em.createNativeQuery("""
                insert into document_counters (org_id, store_id, kind, period, last_value)
                values (:org, :store, :kind, :fy, 1)
                on conflict (store_id, kind, period) do update set last_value = document_counters.last_value + 1
                returning last_value
                """)
                .setParameter("org", TenantContext.current())
                .setParameter("store", store.getId())
                .setParameter("kind", kind.name())
                .setParameter("fy", fy)
                .getSingleResult();
        return kind.prefix + store.getCode() + "/" + fy + "/" + ("%0" + kind.digits + "d").formatted(n.longValue());
    }

    /** Indian financial year, April to March: 2026-12-20 → "2627". */
    public static String financialYear(LocalDate d) {
        int start = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        return "%02d%02d".formatted(start % 100, (start + 1) % 100);
    }
}
