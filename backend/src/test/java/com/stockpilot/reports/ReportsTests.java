package com.stockpilot.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.support.IntegrationTest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/** Report numbers against hand-computed sales, cache HIT/MISS + eviction by stock events, access rules. */
class ReportsTests extends IntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired io.micrometer.core.instrument.MeterRegistry meters;
    @org.springframework.beans.factory.annotation.Autowired ReportCache cache;
    @org.springframework.beans.factory.annotation.Autowired org.springframework.data.redis.core.StringRedisTemplate redis;

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final Duration WAIT = Duration.ofSeconds(20);

    /** A: price 100 / cost 50, B: price 50 / cost 30 (both under Medicines › Tablets), C: price 200 / cost 150 (Devices). */
    private record Shop(Session owner, long storeId, long a, long b, long c) {}

    private Shop shop(String org) {
        Session owner = register(org);
        long medicines = id(body(post(owner, "/api/v1/categories", Map.of("name", "Medicines")), 201), "$.id");
        long tablets = id(body(post(owner, "/api/v1/categories", Map.of("name", "Tablets", "parentId", medicines)), 201), "$.id");
        long devices = id(body(post(owner, "/api/v1/categories", Map.of("name", "Devices")), 201), "$.id");
        long a = product(owner, org + " Alpha", tablets, 120, 100, 50);
        long b = product(owner, org + " Beta", tablets, 60, 50, 30);
        long c = product(owner, org + " Gauge", devices, 250, 200, 150);
        long store = owner.firstStoreId();
        stock(owner, store, a, 100, "-", TODAY.plusDays(200));
        stock(owner, store, b, 100, "-", TODAY.plusDays(200));
        stock(owner, store, c, 10, "-", TODAY.plusDays(200));
        return new Shop(owner, store, a, b, c);
    }

    private long product(Session s, String name, long categoryId, int mrp, int price, int cost) {
        var variant = Map.of("sku", sku("RP"), "name", "Strip", "mrp", mrp, "sellPrice", price, "costPrice", cost,
                "reorderLevel", 5, "reorderQty", 20);
        return id(body(post(s, "/api/v1/products", Map.of("name", name, "categoryId", categoryId, "gstRate", 12,
                "tracksExpiry", false, "variants", List.of(variant))), 201), "$.variants[0].id");
    }

    /** Sells and returns the order JSON. lines: variantId, qty, variantId, qty, ... */
    private String sell(Session s, long storeId, int total, long... lines) {
        var items = new java.util.ArrayList<Map<String, Object>>();
        for (int i = 0; i < lines.length; i += 2) items.add(Map.of("variantId", lines[i], "qty", lines[i + 1]));
        return http.post().uri("/api/v1/stores/" + storeId + "/checkout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("lines", items, "payments", List.of(Map.of("method", "CASH", "amount", total))))
                .exchange().expectStatus().isCreated().expectBody(String.class).returnResult().getResponseBody();
    }

    private void paidDaysAgo(String order, int days) {
        jdbc.update("update sales_orders set paid_at = paid_at - make_interval(days => ?) where id = ?", days, id(order, "$.id"));
    }

    private static double num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).doubleValue();
    }

    @Test
    void reportsMatchHandComputedSales() {
        Shop s = shop("Rpt One");
        String first = sell(s.owner(), s.storeId(), 400, s.a(), 3, s.b(), 2); // 300 + 100
        sell(s.owner(), s.storeId(), 100, s.a(), 1);
        long lineA = JsonPath.<List<Number>>read(first, "$.lines[?(@.variantId == " + s.a() + ")].id").getFirst().longValue();
        post(s.owner(), "/api/v1/orders/" + id(first, "$.id") + "/returns", Map.of("refundMethod", "CASH",
                "lines", List.of(Map.of("lineId", lineA, "qty", 1)))).expectStatus().isCreated();
        paidDaysAgo(sell(s.owner(), s.storeId(), 50, s.b(), 1), 3);    // in the range, 3 days ago
        paidDaysAgo(sell(s.owner(), s.storeId(), 100, s.a(), 1), 40);  // previous period
        // Today: 400 + 100 − 100 refunded = 400 over 2 bills; the range adds 50 three days ago.

        String d = body(get(s.owner(), "/api/v1/stores/" + s.storeId() + "/reports/dashboard?days=30"), 200);
        assertThat(num(d, "$.kpis.netSales")).isEqualTo(450.0);
        assertThat(num(d, "$.kpis.orders")).isEqualTo(3);
        assertThat(num(d, "$.kpis.todayNetSales")).isEqualTo(400.0);
        assertThat(num(d, "$.kpis.todayOrders")).isEqualTo(2);
        assertThat(num(d, "$.kpis.previousNetSales")).isEqualTo(100.0);
        assertThat(num(d, "$.kpis.growthPct")).isEqualTo(350.0);
        assertThat(num(d, "$.kpis.avgBasket")).isEqualTo(150.0);
        // Profit on taxable value (price / 1.12) minus batch cost: A 3 × (89.29 − 50), B 3 × (44.64 − 30)
        assertThat(num(d, "$.kpis.grossProfit")).isCloseTo(3 * (100 / 1.12 - 50) + 3 * (50 / 1.12 - 30), within(0.05));
        assertThat(JsonPath.<List<?>>read(d, "$.trend")).hasSize(30);
        assertThat(JsonPath.<String>read(d, "$.trend[29].day")).isEqualTo(TODAY.toString());
        assertThat(num(d, "$.trend[26].netSales")).isEqualTo(50.0);
        assertThat(num(d, "$.trend[29].units")).isEqualTo(5); // 3 + 2 + 1 − 1 returned
        assertThat(num(d, "$.trend[29].netSales7dAvg")).isCloseTo(450 / 7.0, within(0.01));
        assertThat(JsonPath.<List<Integer>>read(d, "$.topProducts[*].variantId"))
                .containsExactly((int) s.a(), (int) s.b());

        String top = body(get(s.owner(), "/api/v1/stores/" + s.storeId() + "/reports/top-products?from="
                + TODAY.minusDays(6) + "&to=" + TODAY), 200);
        assertThat(num(top, "$.itemsSold")).isEqualTo(2);
        assertThat(num(top, "$.items[0].netSales")).isEqualTo(300.0);
        assertThat(num(top, "$.items[0].units")).isEqualTo(3);
        assertThat(num(top, "$.items[0].sharePct")).isEqualTo(66.67);
        assertThat(num(top, "$.items[1].cumulativeSharePct")).isEqualTo(100.0);
        assertThat(JsonPath.<List<String>>read(top, "$.items[*].abcClass")).containsExactly("A", "A");
        assertThat(JsonPath.<List<Integer>>read(top, "$.items[*].rank")).containsExactly(1, 2);

        // A: 96 on hand, 4 sold in 60 days → 1440 days of cover; B: 97 / 3 → 1940; C never sold.
        String slow = body(get(s.owner(), "/api/v1/stores/" + s.storeId() + "/reports/slow-movers?minCoverDays=1500"), 200);
        assertThat(JsonPath.<List<Integer>>read(slow, "$.items[*].variantId")).containsExactly((int) s.b(), (int) s.c());
        assertThat(num(slow, "$.items[0].daysOfCover")).isEqualTo(1940.0);
        assertThat(JsonPath.<Object>read(slow, "$.items[1].daysOfCover")).isNull();
        assertThat(JsonPath.<Object>read(slow, "$.items[1].lastSoldAt")).isNull();
        assertThat(num(slow, "$.totalValue")).isEqualTo(97 * 30 + 10 * 150.0);

        String val = body(get(s.owner(), "/api/v1/stores/" + s.storeId() + "/reports/stock-valuation"), 200);
        assertThat(JsonPath.<List<String>>read(val, "$.categories[*].category")).containsExactly("Medicines", "Devices");
        assertThat(num(val, "$.categories[0].costValue")).isEqualTo(96 * 50 + 97 * 30.0);
        assertThat(num(val, "$.categories[0].retailValue")).isEqualTo(96 * 100 + 97 * 50.0);
        assertThat(num(val, "$.categories[0].units")).isEqualTo(193);
        assertThat(num(val, "$.categories[1].sharePct")).isEqualTo(16.29);
        assertThat(num(val, "$.totalCost")).isEqualTo(7710 + 1500.0);

        long second = createStore(s.owner(), "R2");
        String stores = body(get(s.owner(), "/api/v1/reports/stores"), 200);
        assertThat(JsonPath.<List<Integer>>read(stores, "$.stores[*].storeId")).containsExactly((int) s.storeId(), (int) second);
        assertThat(num(stores, "$.stores[0].sharePct")).isEqualTo(100.0);
        assertThat(num(stores, "$.stores[0].growthPct")).isEqualTo(350.0);
        assertThat(JsonPath.<Object>read(stores, "$.stores[1].growthPct")).isNull();
    }

    @Test
    void secondReadIsACacheHitAndASaleEvictsIt() {
        Shop s = shop("Rpt Cache");
        sell(s.owner(), s.storeId(), 100, s.a(), 1);
        String uri = "/api/v1/stores/" + s.storeId() + "/reports/dashboard";
        // The opening stock and the sale emit stock.changed; wait until those evictions have landed.
        await().atMost(WAIT).until(() -> jdbc.queryForObject(
                "select count(*) from outbox_events where org_id = (select org_id from stores where id = ?) and published_at is null",
                Integer.class, s.storeId()) == 0);
        await().atMost(WAIT).untilAsserted(() -> {
            get(s.owner(), uri);
            get(s.owner(), uri).expectHeader().valueEquals("X-Cache", "HIT");
        });
        assertThat(num(body(get(s.owner(), uri), 200), "$.kpis.todayOrders")).isEqualTo(1);

        sell(s.owner(), s.storeId(), 50, s.b(), 1);
        await().atMost(WAIT).untilAsserted(() -> {
            var r = get(s.owner(), uri).expectStatus().isOk().expectBody(String.class).returnResult();
            assertThat(num(r.getResponseBody(), "$.kpis.todayOrders")).isEqualTo(2);
        });
        // Other parameters are cached separately.
        get(s.owner(), uri + "?days=7").expectHeader().valueEquals("X-Cache", "MISS");
    }

    @Test
    void aStaleResultIsServedWhileAnotherRequestRefreshesIt() {
        long org = 900_000_000L + System.nanoTime() % 1_000_000; // a scope no real org uses
        String lock = "rpt:lock:rpt:" + org + ":1:probe:p";
        assertThat(cache.get(org, 1, "probe", "p", String.class, () -> "v1").result()).isEqualTo(ReportCache.Result.MISS);
        assertThat(cache.get(org, 1, "probe", "p", String.class, () -> "unused").value()).isEqualTo("v1");

        cache.evict(org, 1);
        cache.flush();
        redis.opsForValue().set(lock, "1"); // another request (or instance) is recomputing it
        var stale = cache.get(org, 1, "probe", "p", String.class, () -> "v2");
        assertThat(stale.result()).isEqualTo(ReportCache.Result.STALE);
        assertThat(stale.value()).isEqualTo("v1");

        redis.delete(lock);
        var fresh = cache.get(org, 1, "probe", "p", String.class, () -> "v2");
        assertThat(fresh.result()).isEqualTo(ReportCache.Result.MISS);
        assertThat(fresh.value()).isEqualTo("v2");
        assertThat(cache.get(org, 1, "probe", "p", String.class, () -> "unused").header()).isEqualTo("HIT");
        assertThat(redis.hasKey(lock)).isFalse(); // the refresher released its lock
    }

    @Test
    void metricsCountPaidSalesErrorCodesAndCacheResults() {
        Shop s = shop("Rpt Metrics");
        double paid = meters.counter("stockpilot.sales.paid").count();
        double hits = meters.counter("stockpilot.reports.cache", "result", "hit").count();
        double outOfStock = meters.counter("stockpilot.api.errors", "code", "OUT_OF_STOCK").count();

        sell(s.owner(), s.storeId(), 200, s.c(), 1);
        http.post().uri("/api/v1/stores/" + s.storeId() + "/checkout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.owner().accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("lines", List.of(Map.of("variantId", s.c(), "qty", 50)),
                        "payments", List.of(Map.of("method", "CASH", "amount", 10000))))
                .exchange().expectStatus().isEqualTo(409);
        String uri = "/api/v1/stores/" + s.storeId() + "/reports/stock-valuation";
        await().atMost(WAIT).untilAsserted(() -> {
            get(s.owner(), uri);
            get(s.owner(), uri).expectHeader().valueEquals("X-Cache", "HIT");
        });

        assertThat(meters.counter("stockpilot.sales.paid").count()).isEqualTo(paid + 1); // the failed one isn't counted
        assertThat(meters.counter("stockpilot.api.errors", "code", "OUT_OF_STOCK").count()).isEqualTo(outOfStock + 1);
        assertThat(meters.counter("stockpilot.reports.cache", "result", "hit").count()).isGreaterThan(hits);
        assertThat(meters.find("stockpilot.outbox.lag").gauge()).isNotNull();
    }

    @Test
    void reportsNeedAManagerOfTheStoreAndValidParameters() {
        Shop s = shop("Rpt Access");
        long other = createStore(s.owner(), "RX");
        Session cashier = inviteAndAccept(s.owner(), "CASHIER", s.storeId());
        Session manager = inviteAndAccept(s.owner(), "MANAGER", other);
        String base = "/api/v1/stores/" + s.storeId() + "/reports/";

        get(cashier, base + "dashboard").expectStatus().isForbidden();
        String denied = body(get(manager, base + "sales-trend"), 403);
        assertThat(JsonPath.<String>read(denied, "$.code")).isEqualTo("STORE_ACCESS_DENIED");
        get(manager, "/api/v1/stores/" + other + "/reports/sales-trend").expectStatus().isOk();
        get(manager, "/api/v1/reports/stores").expectStatus().isForbidden();

        Session stranger = register("Rpt Stranger");
        get(stranger, base + "dashboard").expectStatus().isNotFound();

        var bad = new HashMap<String, String>();
        bad.put("dashboard?days=3", "days must be 7-90");
        bad.put("sales-trend?from=" + TODAY + "&to=" + TODAY.minusDays(1), "from must not be after to");
        bad.put("sales-trend?from=" + TODAY.minusDays(400) + "&to=" + TODAY, "The range can be at most 366 days");
        bad.put("top-products?limit=0", "limit must be 1-500");
        bad.forEach((q, msg) -> assertThat(JsonPath.<String>read(body(get(s.owner(), base + q), 400), "$.detail")).isEqualTo(msg));
    }
}
