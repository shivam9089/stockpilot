package com.stockpilot.sales;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.support.IntegrationTest;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Shared setup for sales tests: an org with stocked items, checkout calls, ledger checks. */
abstract class SalesFixtures extends IntegrationTest {

    @Autowired protected JdbcTemplate jdbc;

    /** Product with GST 12%: MRP 100, sell price 90 (tax-inclusive), cost 60. */
    protected record Shop(Session owner, long storeId, long variantId, long variant2Id) {}

    protected Shop shop(String org) {
        Session owner = register(org);
        String p = createProduct(owner, org + " Syrup", true, sku("SA"), sku("SB"));
        return new Shop(owner, owner.firstStoreId(), id(p, "$.variants[0].id"), id(p, "$.variants[1].id"));
    }

    protected void stock(Session s, long storeId, long variantId, int qty, String batchNo, LocalDate expiry) {
        post(s, "/api/v1/stores/" + storeId + "/adjustments", Map.of("reason", "OPENING_STOCK", "lines",
                List.of(Map.of("variantId", variantId, "qtyDelta", qty, "batchNo", batchNo,
                        "expiryDate", expiry.toString())))).expectStatus().isCreated();
    }

    protected static Map<String, Object> line(long variantId, int qty) {
        return Map.of("variantId", variantId, "qty", qty);
    }

    protected static Map<String, Object> cash(Object amount) {
        return Map.of("method", "CASH", "amount", amount);
    }

    protected static Map<String, Object> sale(List<?> lines, List<?> payments) {
        return Map.of("lines", lines, "payments", payments);
    }

    protected static String newKey() {
        return UUID.randomUUID().toString();
    }

    protected RestTestClient.ResponseSpec checkout(Session s, long storeId, String key, Object body) {
        var req = http.post().uri("/api/v1/stores/" + storeId + "/checkout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken())
                .contentType(MediaType.APPLICATION_JSON);
        if (key != null) req = req.header("Idempotency-Key", key);
        return req.body(body).exchange();
    }

    protected String checkoutOk(Session s, long storeId, Object body) {
        return body(checkout(s, storeId, newKey(), body), 201);
    }

    protected int onHand(Session s, long storeId, long variantId) {
        return JsonPath.read(body(get(s, "/api/v1/stores/" + storeId + "/stock/" + variantId), 200), "$.item.onHand");
    }

    protected int reserved(long storeId, long variantId) {
        Integer r = jdbc.queryForObject("select reserved from stock_levels where store_id = ? and variant_id = ?",
                Integer.class, storeId, variantId);
        return r == null ? 0 : r;
    }

    protected int batchQty(long storeId, long variantId, String batchNo) {
        return jdbc.queryForObject("select qty_on_hand from batches where store_id = ? and variant_id = ? and batch_no = ?",
                Integer.class, storeId, variantId, batchNo);
    }

    /** on_hand = Σ batches = Σ ledger for every stock row of the store, and 0 ≤ reserved ≤ on_hand. */
    protected void assertLedgerBalanced(long storeId) {
        Integer mismatches = jdbc.queryForObject("""
                select count(*) from stock_levels l
                where l.store_id = ? and (
                  l.on_hand <> coalesce((select sum(b.qty_on_hand) from batches b
                                         where b.store_id = l.store_id and b.variant_id = l.variant_id), 0)
                  or l.on_hand <> coalesce((select sum(m.qty_delta) from stock_movements m
                                         where m.store_id = l.store_id and m.variant_id = l.variant_id), 0)
                  or l.reserved < 0 or l.reserved > l.on_hand)
                """, Integer.class, storeId);
        assertThat(mismatches).isZero();
    }
}
