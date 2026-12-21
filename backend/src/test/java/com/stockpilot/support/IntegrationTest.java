package com.stockpilot.support;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.TestcontainersConfiguration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Base for HTTP-level tests: whole app on a random port, real Postgres + Redis containers.
 * Every subclass uses the same configuration, so Spring reuses one context for all of them.
 * Tests isolate themselves with unique emails/orgs rather than cleaning tables.
 */
@Import({TestcontainersConfiguration.class, IntegrationTest.MailConfig.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.rate-limit.login-per-ip-per-minute=10000",
        "app.rate-limit.login-per-account-per-minute=10000",
        "app.rate-limit.forgot-per-ip-per-minute=10000",
        "app.jwt.refresh-grace=0s",
        "spring.jpa.properties.hibernate.generate_statistics=true", // for query-count assertions
        "app.events.publish-interval=100ms", "app.reports.evict-interval=200ms",
        "app.jobs.expiry-cron=-", "app.jobs.reorder-cron=-", "app.jobs.reconcile-cron=-" // tests start jobs themselves
})
@AutoConfigureRestTestClient
public abstract class IntegrationTest {

    public static final String PASSWORD = "Passw0rd!";

    @TestConfiguration(proxyBeanMethods = false)
    static class MailConfig {
        @Bean
        @Primary
        CapturingMailer capturingMailer() {
            return new CapturingMailer();
        }
    }

    /** A signed-in user: access token, refresh cookie ("sp_refresh=..."), and the auth response body. */
    public record Session(String email, String accessToken, String refreshCookie, String body) {
        public <T> T read(String path) {
            return JsonPath.read(body, path);
        }

        public long firstStoreId() {
            return ((Number) read("$.user.stores[0].id")).longValue();
        }
    }

    @Autowired protected RestTestClient http;
    @Autowired protected CapturingMailer mail;

    protected static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    }

    protected Session register(String orgName) {
        String email = uniqueEmail("owner");
        var result = http.post().uri("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("organizationName", orgName, "storeName", orgName + " Main", "name", "Owner " + orgName,
                        "email", email, "password", PASSWORD))
                .exchange().expectStatus().isCreated().expectBody(String.class).returnResult();
        return session(email, result);
    }

    protected Session login(String email, String password) {
        var result = http.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", email, "password", password))
                .exchange().expectStatus().isOk().expectBody(String.class).returnResult();
        return session(email, result);
    }

    protected static Session session(String email, EntityExchangeResult<String> result) {
        String body = result.getResponseBody();
        return new Session(email, JsonPath.read(body, "$.accessToken"), refreshCookie(result), body);
    }

    protected static String refreshCookie(EntityExchangeResult<?> result) {
        String header = result.getResponseHeaders().getFirst(HttpHeaders.SET_COOKIE);
        if (header == null) throw new AssertionError("No Set-Cookie header");
        return header.split(";", 2)[0];
    }

    protected RestTestClient.ResponseSpec get(Session s, String uri) {
        return http.get().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken()).exchange();
    }

    protected RestTestClient.ResponseSpec post(Session s, String uri, Object body) {
        return http.post().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken())
                .contentType(MediaType.APPLICATION_JSON).body(body).exchange();
    }

    protected RestTestClient.ResponseSpec patch(Session s, String uri, Object body) {
        return http.patch().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken())
                .contentType(MediaType.APPLICATION_JSON).body(body).exchange();
    }

    protected RestTestClient.ResponseSpec refresh(String cookie) {
        return http.post().uri("/api/v1/auth/refresh").header(HttpHeaders.COOKIE, cookie).exchange();
    }

    protected static long id(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    protected static String body(RestTestClient.ResponseSpec spec, int status) {
        return spec.expectStatus().isEqualTo(status).expectBody(String.class).returnResult().getResponseBody();
    }

    /** Creates a product with one variant per SKU (MRP 100, price 90, cost 60). Returns the response JSON. */
    protected String createProduct(Session s, String name, boolean tracksExpiry, String... skus) {
        var variants = java.util.Arrays.stream(skus).map(sku -> Map.of("sku", sku, "name", "Pack " + sku,
                "mrp", 100, "sellPrice", 90, "costPrice", 60, "reorderLevel", 10, "reorderQty", 50)).toList();
        return body(post(s, "/api/v1/products", Map.of("name", name, "gstRate", 12, "tracksExpiry", tracksExpiry,
                "variants", variants)), 201);
    }

    protected static String sku(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 6);
    }

    /** Owner creates a store; returns its id. */
    protected long createStore(Session owner, String code) {
        String body = post(owner, "/api/v1/stores", Map.of("code", code, "name", "Store " + code, "type", "OUTLET"))
                .expectStatus().isCreated().expectBody(String.class).returnResult().getResponseBody();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    @Autowired protected org.springframework.jdbc.core.JdbcTemplate jdbc;

    /** Opening stock of one batch. */
    protected void stock(Session s, long storeId, long variantId, int qty, String batchNo, java.time.LocalDate expiry) {
        post(s, "/api/v1/stores/" + storeId + "/adjustments", Map.of("reason", "OPENING_STOCK", "lines",
                java.util.List.of(Map.of("variantId", variantId, "qtyDelta", qty, "batchNo", batchNo,
                        "expiryDate", expiry.toString())))).expectStatus().isCreated();
    }

    protected int onHand(Session s, long storeId, long variantId) {
        return JsonPath.read(body(get(s, "/api/v1/stores/" + storeId + "/stock/" + variantId), 200), "$.item.onHand");
    }

    protected Integer batchQty(long storeId, long variantId, String batchNo) {
        var rows = jdbc.queryForList("select qty_on_hand from batches where store_id = ? and variant_id = ? and batch_no = ?",
                Integer.class, storeId, variantId, batchNo);
        return rows.isEmpty() ? null : rows.getFirst();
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
        org.assertj.core.api.Assertions.assertThat(mismatches).isZero();
    }

    /** Owner invites a user to the given stores, who accepts. Returns the new user's session. */
    protected Session inviteAndAccept(Session owner, String role, long... storeIds) {
        String email = uniqueEmail(role.toLowerCase());
        post(owner, "/api/v1/invites", Map.of("email", email, "role", role, "storeIds", storeIds))
                .expectStatus().isCreated();
        String token = mail.lastTokenFor(email);
        var result = http.post().uri("/api/v1/auth/invites/accept").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("token", token, "name", "New " + role, "password", PASSWORD))
                .exchange().expectStatus().isCreated().expectBody(String.class).returnResult();
        return session(email, result);
    }
}
