package com.stockpilot.reports;

import com.stockpilot.common.events.DomainEvent;
import com.stockpilot.common.events.EventHandler;
import com.stockpilot.common.events.EventTypes;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * stock.changed → the store's cached reports are stale. Every sale, return, cancellation,
 * receipt, transfer and adjustment posts to the ledger, which emits stock.changed, so this one
 * event covers sales too. Eviction lags the commit by the outbox + Kafka delay (about a second)
 * plus the flush interval ({@link ReportCache#flush}); the cache TTL bounds it if events stall.
 */
@Component
public class ReportCacheInvalidator implements EventHandler {

    private final ReportCache cache;

    public ReportCacheInvalidator(ReportCache cache) {
        this.cache = cache;
    }

    @Override
    public String name() {
        return "report-cache";
    }

    @Override
    public Set<String> types() {
        return Set.of(EventTypes.STOCK_CHANGED);
    }

    @Override
    public void handle(DomainEvent event) {
        cache.evict(event.orgId(), event.longValue("storeId"));
    }
}
