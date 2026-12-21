package com.stockpilot.reports;

import com.stockpilot.common.web.Nullable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Report rows are read-only projections built straight from SQL (no entities), so they can be
 * cached as JSON. Money is net of refunds and tax-inclusive unless the name says otherwise.
 */
public final class ReportDtos {

    private ReportDtos() {}

    public record Range(LocalDate from, LocalDate to) {}

    /** One calendar day (org timezone). netSales7dAvg is a trailing 7-day moving average. */
    public record TrendPoint(LocalDate day, long orders, long units, BigDecimal netSales, BigDecimal grossProfit,
            BigDecimal netSales7dAvg) {}

    public record SalesTrend(Range range, List<TrendPoint> points) {}

    /** abcClass: A = items making the first 80% of revenue, B = the next 15%, C = the rest. */
    public record TopProduct(int rank, long variantId, String sku, String productName, String variantName,
            long units, BigDecimal netSales, BigDecimal grossProfit, BigDecimal sharePct,
            BigDecimal cumulativeSharePct, String abcClass) {}

    public record TopProducts(Range range, long itemsSold, List<TopProduct> items) {}

    /** daysOfCover is null when nothing sold in the window (dead stock); lastSoldAt looks back a year at most. */
    public record SlowMover(long variantId, String sku, String productName, String variantName, int onHand,
            long unitsSold, @Nullable BigDecimal daysOfCover, BigDecimal stockValue, @Nullable Instant lastSoldAt) {}

    public record SlowMovers(int windowDays, int minCoverDays, BigDecimal totalValue, List<SlowMover> items) {}

    public record CategoryValue(@Nullable Long categoryId, String category, long units, BigDecimal costValue,
            BigDecimal retailValue, BigDecimal expiredCostValue, BigDecimal sharePct) {}

    public record StockValuation(BigDecimal totalCost, BigDecimal totalRetail, List<CategoryValue> categories) {}

    public record StorePerformance(int rank, long storeId, String code, String name, long orders,
            BigDecimal netSales, BigDecimal avgBasket, BigDecimal sharePct, BigDecimal previousNetSales,
            @Nullable BigDecimal growthPct) {}

    public record StoreComparison(Range range, List<StorePerformance> stores) {}

    /** previous* = the same number of days just before the range. */
    public record Kpis(BigDecimal netSales, BigDecimal previousNetSales, @Nullable BigDecimal growthPct, long orders,
            BigDecimal avgBasket, BigDecimal grossProfit, @Nullable BigDecimal grossMarginPct, BigDecimal todayNetSales,
            long todayOrders) {}

    public record Dashboard(Range range, Kpis kpis, List<TrendPoint> trend, List<TopProduct> topProducts) {}
}
