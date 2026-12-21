package com.stockpilot.reports;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.reports.ReportCache.Cached;
import com.stockpilot.reports.ReportDtos.Dashboard;
import com.stockpilot.reports.ReportDtos.SalesTrend;
import com.stockpilot.reports.ReportDtos.SlowMovers;
import com.stockpilot.reports.ReportDtos.StockValuation;
import com.stockpilot.reports.ReportDtos.StoreComparison;
import com.stockpilot.reports.ReportDtos.TopProducts;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reports for managers and owners. Responses carry {@code X-Cache: HIT|MISS|STALE}. The store check
 * runs before the cache lookup, so a cached report is never served to someone without access.
 */
@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasAnyRole('OWNER','MANAGER')")
@ApiResponse(responseCode = "200", headers = @Header(name = "X-Cache",
        description = "HIT, MISS, or STALE (the previous result, while another request recomputes it)"))
public class ReportController {

    static final int MAX_DAYS = 366;

    private final ReportService reports;
    private final ReportCache cache;
    private final StoreAccessService access;

    public ReportController(ReportService reports, ReportCache cache, StoreAccessService access) {
        this.reports = reports;
        this.cache = cache;
        this.access = access;
    }

    @Operation(summary = "KPIs, daily trend and top 5 items for the last `days` days (ending today)")
    @GetMapping("/stores/{storeId}/reports/dashboard")
    public ResponseEntity<Dashboard> dashboard(@PathVariable long storeId, @RequestParam(defaultValue = "30") int days) {
        access.require(storeId);
        check(days >= 7 && days <= 90, "days must be 7-90");
        LocalDate today = reports.today(); // part of the key: "the last 30 days" moves at midnight
        return respond(cache.get(TenantContext.current(), storeId, "dashboard", days + ":" + today, Dashboard.class,
                () -> reports.dashboard(storeId, days)));
    }

    @Operation(summary = "Net sales, orders, units and gross profit per day, with a 7-day moving average")
    @GetMapping("/stores/{storeId}/reports/sales-trend")
    public ResponseEntity<SalesTrend> salesTrend(@PathVariable long storeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        access.require(storeId);
        LocalDate[] r = range(from, to);
        return respond(cache.get(TenantContext.current(), storeId, "trend", r[0] + ":" + r[1], SalesTrend.class,
                () -> reports.salesTrend(storeId, r[0], r[1])));
    }

    @Operation(summary = "Best sellers by net sales, with rank, share of revenue and ABC class")
    @GetMapping("/stores/{storeId}/reports/top-products")
    public ResponseEntity<TopProducts> topProducts(@PathVariable long storeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "50") int limit) {
        access.require(storeId);
        check(limit >= 1 && limit <= 500, "limit must be 1-500");
        LocalDate[] r = range(from, to);
        return respond(cache.get(TenantContext.current(), storeId, "top", r[0] + ":" + r[1] + ":" + limit,
                TopProducts.class, () -> reports.topProducts(storeId, r[0], r[1], limit)));
    }

    @Operation(summary = "Stock that would last at least minCoverDays at its recent sales rate, or didn't sell")
    @GetMapping("/stores/{storeId}/reports/slow-movers")
    public ResponseEntity<SlowMovers> slowMovers(@PathVariable long storeId,
            @RequestParam(defaultValue = "60") int windowDays,
            @RequestParam(defaultValue = "120") int minCoverDays,
            @RequestParam(defaultValue = "100") int limit) {
        access.require(storeId);
        check(windowDays >= 7 && windowDays <= 365, "windowDays must be 7-365");
        check(minCoverDays >= 1 && minCoverDays <= 3650, "minCoverDays must be 1-3650");
        check(limit >= 1 && limit <= 500, "limit must be 1-500");
        return respond(cache.get(TenantContext.current(), storeId, "slow",
                windowDays + ":" + minCoverDays + ":" + limit + ":" + reports.today(), SlowMovers.class,
                () -> reports.slowMovers(storeId, windowDays, minCoverDays, limit)));
    }

    @Operation(summary = "Stock on hand at cost and at selling price, by top-level category")
    @GetMapping("/stores/{storeId}/reports/stock-valuation")
    public ResponseEntity<StockValuation> stockValuation(@PathVariable long storeId) {
        access.require(storeId);
        return respond(cache.get(TenantContext.current(), storeId, "valuation", reports.today().toString(),
                StockValuation.class, () -> reports.stockValuation(storeId)));
    }

    @Operation(summary = "Owners: every store ranked by net sales, with growth against the previous period")
    @PreAuthorize("hasRole('OWNER')")
    @GetMapping("/reports/stores")
    public ResponseEntity<StoreComparison> storeComparison(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate[] r = range(from, to);
        return respond(cache.get(TenantContext.current(), 0, "stores", r[0] + ":" + r[1], StoreComparison.class,
                () -> reports.storeComparison(r[0], r[1])));
    }

    /** Defaults to the last 30 days ending today (org timezone). */
    private LocalDate[] range(LocalDate from, LocalDate to) {
        LocalDate end = to != null ? to : reports.today();
        LocalDate start = from != null ? from : end.minusDays(29);
        check(!start.isAfter(end), "from must not be after to");
        check(ChronoUnit.DAYS.between(start, end) < MAX_DAYS, "The range can be at most " + MAX_DAYS + " days");
        return new LocalDate[] {start, end};
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw ApiException.badRequest("VALIDATION_FAILED", message);
    }

    private static <T> ResponseEntity<T> respond(Cached<T> c) {
        return ResponseEntity.ok().header("X-Cache", c.header()).body(c.value());
    }
}
