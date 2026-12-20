package com.stockpilot.sales;

import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.common.time.OrgClock;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Held bills don't hold stock forever: every minute, orders left RESERVED for longer than
 * app.sales.reservation-ttl are cancelled and their stock released.
 * The scan is cross-tenant (plain JDBC, so explicitly not tenant-filtered); each order is then
 * expired in its own transaction as its own organization. One instance only for now: ShedLock
 * arrives with the other scheduled jobs in Week 6.
 */
@Component
public class ReservationExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryJob.class);

    private final JdbcTemplate jdbc;
    private final SalesService sales;
    private final OrderViews views;
    private final OrgClock clock;

    public ReservationExpiryJob(JdbcTemplate jdbc, SalesService sales, OrderViews views, OrgClock clock) {
        this.jdbc = jdbc;
        this.sales = sales;
        this.views = views;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.sales.reservation-sweep:60s}", initialDelayString = "${app.sales.reservation-sweep:60s}")
    public void run() {
        sweep();
    }

    /** @return how many reservations were released */
    public int sweep() {
        Instant cutoff = clock.now().minus(views.reservationTtl());
        List<long[]> due = jdbc.query("select id, org_id from sales_orders where status = 'RESERVED' and reserved_at < ? "
                + "order by reserved_at limit 500", (rs, i) -> new long[] {rs.getLong(1), rs.getLong(2)}, Timestamp.from(cutoff));
        int expired = 0;
        for (long[] row : due) {
            try {
                // The tenant must be set before the transaction opens; expireReservation opens it.
                boolean done = TenantContext.callAs(row[1],
                        () -> sales.expireReservation(row[0], cutoff));
                if (done) expired++;
            } catch (RuntimeException e) {
                log.warn("Could not expire reservation on order {}: {}", row[0], e.toString());
            }
        }
        if (expired > 0) log.info("Released {} expired reservation(s)", expired);
        return expired;
    }
}
