package com.stockpilot.alerts;

import com.stockpilot.common.events.DomainEvent;
import com.stockpilot.common.events.EventHandler;
import com.stockpilot.common.events.EventTypes;
import com.stockpilot.common.mail.Mailer;
import com.stockpilot.common.security.AppProperties;
import com.stockpilot.common.tenancy.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Emails the people who look after a store (its managers and the owners): one mail per new
 * LOW_STOCK or LEDGER_MISMATCH alert, and one digest per store after the nightly expiry scan,
 * rather than one mail per expiring batch. Runs after commit, off the request path.
 */
@Component
public class AlertNotifier implements EventHandler {

    private final JdbcTemplate jdbc;
    private final Mailer mailer;
    private final String webUrl;

    public AlertNotifier(JdbcTemplate jdbc, Mailer mailer, AppProperties props) {
        this.jdbc = jdbc;
        this.mailer = mailer;
        this.webUrl = props.webUrl();
    }

    @Override
    public String name() {
        return "alert-emails";
    }

    @Override
    public Set<String> types() {
        return Set.of(EventTypes.ALERT_RAISED, EventTypes.EXPIRY_DIGEST);
    }

    @Override
    public void handle(DomainEvent event) {
        long storeId = event.longValue("storeId");
        String store = jdbc.queryForObject("select name from stores where id = ? and org_id = ?", String.class,
                storeId, TenantContext.current());
        String link = webUrl + "/alerts?store=" + storeId;
        if (event.type().equals(EventTypes.EXPIRY_DIGEST)) {
            long near = event.longValue("nearExpiry"), expired = event.longValue("expired");
            send(storeId, "Expiry check for " + store + ": " + expired + " expired, " + near + " expiring soon",
                    "Tonight's expiry check found new batches in " + store + ":\n\n"
                            + "  Expired: " + expired + "\n  Expiring within 30 days: " + near + "\n\nReview them: " + link);
            return;
        }
        String type = (String) event.data().get("type");
        if (!type.equals(AlertType.LOW_STOCK.name()) && !type.equals(AlertType.LEDGER_MISMATCH.name())) return;
        var rows = jdbc.queryForList("""
                select a.message, a.status, p.name || ' ' || v.name as item, v.sku from alerts a
                join product_variants v on v.id = a.variant_id join products p on p.id = v.product_id
                where a.id = ? and a.org_id = ?
                """, event.longValue("alertId"), TenantContext.current());
        if (rows.isEmpty() || !"OPEN".equals(rows.getFirst().get("status"))) return; // already resolved: no news
        Map<String, Object> a = rows.getFirst();
        String what = type.equals(AlertType.LOW_STOCK.name()) ? "Low stock" : "Stock ledger mismatch";
        send(storeId, what + " in " + store + ": " + a.get("item"),
                what + " in " + store + "\n\n" + a.get("item") + " (" + a.get("sku") + ")\n" + a.get("message")
                        + "\n\nOpen alerts: " + link);
    }

    private void send(long storeId, String subject, String text) {
        List<String> to = jdbc.queryForList("""
                select u.email from users u where u.org_id = ? and u.active and (u.role = 'OWNER'
                   or (u.role = 'MANAGER' and exists (select 1 from user_stores us where us.user_id = u.id and us.store_id = ?)))
                """, String.class, TenantContext.current(), storeId);
        for (String email : to) mailer.send(email, subject, text);
    }
}
