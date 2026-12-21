package com.stockpilot.common.activity;

import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.security.CurrentUser;
import com.stockpilot.common.web.Nullable;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The human-readable history of a document: "Sent to supplier", "Received 12 units (2 lines)",
 * "Dispatched". Written in the same transaction as the change it describes, so the timeline
 * never shows something that rolled back. (Field-level history stays with Envers on the catalog;
 * for documents the meaningful unit is the action, which Envers row snapshots can't express.)
 */
@Service
public class ActivityLog {

    public record Entry(long id, Instant at, String action, @Nullable String detail, @Nullable String userName) {}

    @PersistenceContext
    private EntityManager em;

    /** "1 line", "3 lines". */
    public static String count(long n, String noun) {
        return n + " " + noun + (n == 1 ? "" : "s");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(DocType type, long docId, String action, String detail) {
        AuthUser user = CurrentUser.orNull();
        em.persist(new DocumentActivity(type, docId, action, detail, user == null ? null : user.userId()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Entry> timeline(DocType type, long docId) {
        em.flush(); // include entries recorded earlier in this transaction
        return em.createQuery("""
                        select a.id, a.createdAt, a.action, a.detail, u.name from DocumentActivity a
                        left join AppUser u on u.id = a.userId
                        where a.docType = :t and a.docId = :d order by a.id
                        """, Object[].class)
                .setParameter("t", type).setParameter("d", docId).getResultList().stream()
                .map(r -> new Entry((Long) r[0], (Instant) r[1], (String) r[2], (String) r[3], (String) r[4]))
                .toList();
    }
}
