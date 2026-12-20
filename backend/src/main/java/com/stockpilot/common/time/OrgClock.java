package com.stockpilot.common.time;

import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.org.Organization;
import com.stockpilot.org.OrganizationRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

/**
 * Calendar questions ("is this batch expired?", "was this sold today?") are answered in the
 * organization's timezone, never the server's. Works without a signed-in user (scheduled jobs),
 * because it reads the tenant from {@link TenantContext}.
 */
@Component
public class OrgClock {

    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Kolkata");

    private final OrganizationRepository orgs;
    private final Clock clock;

    public OrgClock(OrganizationRepository orgs) {
        this.orgs = orgs;
        this.clock = Clock.systemUTC();
    }

    public ZoneId zone() {
        long org = TenantContext.current();
        if (org <= 0) return DEFAULT_ZONE;
        return orgs.findById(org).map(Organization::getTimezone).map(ZoneId::of).orElse(DEFAULT_ZONE);
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(zone()));
    }

    public LocalDate dateOf(Instant instant) {
        return instant.atZone(zone()).toLocalDate();
    }

    public Instant now() {
        return clock.instant();
    }
}
