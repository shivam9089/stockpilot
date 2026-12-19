package com.stockpilot.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.support.IntegrationTest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class InventoryTests extends IntegrationTest {

    @Autowired JdbcTemplate jdbc;

    private record Item(Session owner, long storeId, long productId, long variantId) {}

    private Item item(String org, boolean tracksExpiry) {
        Session owner = register(org);
        String created = createProduct(owner, org + " Tablets", tracksExpiry, sku("IT"));
        return new Item(owner, owner.firstStoreId(), id(created, "$.id"), id(created, "$.variants[0].id"));
    }

    private RestTestResult adjust(Item it, String reason, Map<String, Object>... lines) {
        return new RestTestResult(post(it.owner(), "/api/v1/stores/" + it.storeId() + "/adjustments",
                Map.of("reason", reason, "lines", List.of(lines))));
    }

    private record RestTestResult(org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec spec) {}

    private static Map<String, Object> line(long variantId, int qty) {
        return Map.of("variantId", variantId, "qtyDelta", qty);
    }

    private static Map<String, Object> batch(long variantId, int qty, String batchNo, LocalDate expiry) {
        return Map.of("variantId", variantId, "qtyDelta", qty, "batchNo", batchNo, "expiryDate", expiry.toString());
    }

    private String stockOf(Item it) {
        return body(get(it.owner(), "/api/v1/stores/" + it.storeId() + "/stock/" + it.variantId()), 200);
    }

    /** on_hand = Σ batches = Σ ledger, for every (store, variant) of this store. */
    private void assertLedgerBalanced(long storeId) {
        Integer mismatches = jdbc.queryForObject("""
                select count(*) from stock_levels l
                where l.store_id = ? and (
                  l.on_hand <> coalesce((select sum(b.qty_on_hand) from batches b
                                         where b.store_id = l.store_id and b.variant_id = l.variant_id), 0)
                  or l.on_hand <> coalesce((select sum(m.qty_delta) from stock_movements m
                                         where m.store_id = l.store_id and m.variant_id = l.variant_id), 0))
                """, Integer.class, storeId);
        assertThat(mismatches).isZero();
    }

    @Test
    void openingStockCreatesBatchesAndNeedsExpiryWhenTracked() {
        Item it = item("Inv One", true);
        LocalDate soon = LocalDate.now().plusDays(20), later = LocalDate.now().plusDays(400);

        adjust(it, "OPENING_STOCK", line(it.variantId(), 10)).spec().expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("EXPIRY_REQUIRED");

        adjust(it, "OPENING_STOCK", batch(it.variantId(), 30, "B-LATE", later)).spec().expectStatus().isCreated();
        adjust(it, "OPENING_STOCK", batch(it.variantId(), 12, "B-SOON", soon)).spec().expectStatus().isCreated();

        String detail = stockOf(it);
        assertThat(JsonPath.<Integer>read(detail, "$.item.onHand")).isEqualTo(42);
        assertThat(JsonPath.<String>read(detail, "$.item.nextExpiry")).isEqualTo(soon.toString());
        assertThat(JsonPath.<List<String>>read(detail, "$.batches[*].batchNo")).containsExactly("B-SOON", "B-LATE");
        assertThat(JsonPath.<List<Integer>>read(detail, "$.recentMovements[*].balanceAfter")).containsExactly(42, 30);

        String summary = body(get(it.owner(), "/api/v1/stores/" + it.storeId() + "/stock/summary"), 200);
        assertThat(JsonPath.<Integer>read(summary, "$.unitsOnHand")).isEqualTo(42);
        assertThat(JsonPath.<Double>read(summary, "$.stockValue")).isEqualTo(42 * 60.0);
        assertThat(JsonPath.<Integer>read(summary, "$.expiringSoon")).isEqualTo(1);
        assertLedgerBalanced(it.storeId());
    }

    @Test
    void removalsTakeEarliestExpiryFirstAcrossBatches() {
        Item it = item("Inv Two", true);
        adjust(it, "OPENING_STOCK", batch(it.variantId(), 5, "LATE", LocalDate.now().plusDays(300))).spec().expectStatus().isCreated();
        adjust(it, "OPENING_STOCK", batch(it.variantId(), 4, "EARLY", LocalDate.now().plusDays(10))).spec().expectStatus().isCreated();

        String res = body(adjust(it, "DAMAGE", line(it.variantId(), -6)).spec(), 201);
        // 4 from EARLY (empties it), then 2 from LATE
        assertThat(JsonPath.<List<String>>read(res, "$.movements[*].batchNo")).containsExactly("EARLY", "LATE");
        assertThat(JsonPath.<List<Integer>>read(res, "$.movements[*].qtyDelta")).containsExactly(-4, -2);
        assertThat(JsonPath.<List<Integer>>read(res, "$.movements[*].balanceAfter")).containsExactly(5, 3);

        String detail = stockOf(it);
        assertThat(JsonPath.<List<String>>read(detail, "$.batches[*].batchNo")).containsExactly("LATE");
        assertLedgerBalanced(it.storeId());
    }

    @Test
    void cannotRemoveMoreThanAvailableAndNothingIsPosted() {
        Item it = item("Inv Three", false);
        adjust(it, "OPENING_STOCK", line(it.variantId(), 3)).spec().expectStatus().isCreated();
        adjust(it, "THEFT", line(it.variantId(), -4)).spec().expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("INSUFFICIENT_STOCK");
        assertThat(JsonPath.<Integer>read(stockOf(it), "$.item.onHand")).isEqualTo(3);
        Integer adjustments = jdbc.queryForObject("select count(*) from stock_adjustments where store_id = ?",
                Integer.class, it.storeId());
        assertThat(adjustments).isEqualTo(1); // the failed one rolled back entirely
    }

    @Test
    void reasonsLimitDirection() {
        Item it = item("Inv Four", false);
        adjust(it, "OPENING_STOCK", line(it.variantId(), -1)).spec().expectStatus().isBadRequest();
        adjust(it, "DAMAGE", line(it.variantId(), 5)).spec().expectStatus().isBadRequest();
        adjust(it, "COUNT_CORRECTION", line(it.variantId(), 5)).spec().expectStatus().isCreated();
        adjust(it, "OPENING_STOCK", line(it.variantId(), 1), line(it.variantId(), 2)).spec()
                .expectStatus().isBadRequest().expectBody().jsonPath("$.code").isEqualTo("DUPLICATE_LINE");
    }

    @Test
    void cashierCanReadOwnStoreButNotAdjust() {
        Item it = item("Inv Five", false);
        long other = createStore(it.owner(), "OTH");
        Session cashier = inviteAndAccept(it.owner(), "CASHIER", it.storeId());

        get(cashier, "/api/v1/stores/" + it.storeId() + "/stock").expectStatus().isOk();
        get(cashier, "/api/v1/stores/" + other + "/stock").expectStatus().isForbidden();
        post(cashier, "/api/v1/stores/" + it.storeId() + "/adjustments", Map.of("reason", "OPENING_STOCK",
                "lines", List.of(line(it.variantId(), 1)))).expectStatus().isForbidden();

        Session stranger = register("Inv Five B");
        get(stranger, "/api/v1/stores/" + it.storeId() + "/stock").expectStatus().isNotFound();
    }

    @Test
    void stockListFiltersLowAndExpiring() {
        Item it = item("Inv Six", true); // reorder level 10
        String second = createProduct(it.owner(), "Plenty Capsules", true, sku("PL"));
        long plenty = id(second, "$.variants[0].id");
        adjust(it, "OPENING_STOCK", batch(it.variantId(), 4, "X1", LocalDate.now().plusDays(5))).spec().expectStatus().isCreated();
        adjust(it, "OPENING_STOCK", batch(plenty, 200, "Y1", LocalDate.now().plusDays(500))).spec().expectStatus().isCreated();

        createProduct(it.owner(), "Never Stocked Syrup", true, sku("NS")); // in catalog, never stocked here

        String base = "/api/v1/stores/" + it.storeId() + "/stock";
        get(it.owner(), base).expectBody().jsonPath("$.totalElements").isEqualTo(3)
                .jsonPath("$.items[?(@.productName == 'Never Stocked Syrup')].stocked").isEqualTo(java.util.List.of(false))
                .jsonPath("$.items[?(@.productName == 'Never Stocked Syrup')].lowStock").isEqualTo(java.util.List.of(false));
        get(it.owner(), base + "?lowStock=true").expectBody()
                .jsonPath("$.totalElements").isEqualTo(1).jsonPath("$.items[0].variantId").isEqualTo(it.variantId())
                .jsonPath("$.items[0].lowStock").isEqualTo(true);
        get(it.owner(), base + "?expiringWithinDays=30").expectBody()
                .jsonPath("$.totalElements").isEqualTo(1).jsonPath("$.items[0].variantId").isEqualTo(it.variantId());
        get(it.owner(), base + "?sort=-onHand").expectBody().jsonPath("$.items[0].variantId").isEqualTo(plenty);
        get(it.owner(), base + "?q=plenty").expectBody().jsonPath("$.totalElements").isEqualTo(1);
    }

    @Test
    void ledgerRowsCannotBeEdited() {
        Item it = item("Inv Seven", false);
        adjust(it, "OPENING_STOCK", line(it.variantId(), 5)).spec().expectStatus().isCreated();
        assertThatThrownBy(() -> jdbc.update("update stock_movements set qty_delta = 500 where store_id = ?", it.storeId()))
                .hasMessageContaining("append-only");
    }

    @Test
    void concurrentRemovalsNeverOversell() throws Exception {
        Item it = item("Inv Eight", false);
        adjust(it, "OPENING_STOCK", line(it.variantId(), 5)).spec().expectStatus().isCreated();

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Callable<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            jobs.add(() -> post(it.owner(), "/api/v1/stores/" + it.storeId() + "/adjustments",
                    Map.of("reason", "DAMAGE", "lines", List.of(line(it.variantId(), -1))))
                    .returnResult(String.class).getStatus().value());
        }
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : pool.invokeAll(jobs)) statuses.add(f.get());
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(5);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 5);
        assertThat(JsonPath.<Integer>read(stockOf(it), "$.item.onHand")).isZero();
        assertLedgerBalanced(it.storeId());
    }

    @Test
    void stockAcrossStoresAndLedgerFilters() {
        Item it = item("Inv Nine", false);
        long branch = createStore(it.owner(), "BR9");
        adjust(it, "OPENING_STOCK", line(it.variantId(), 8)).spec().expectStatus().isCreated();
        post(it.owner(), "/api/v1/stores/" + branch + "/adjustments", Map.of("reason", "OPENING_STOCK",
                "lines", List.of(line(it.variantId(), 3)))).expectStatus().isCreated();
        adjust(it, "DAMAGE", line(it.variantId(), -1)).spec().expectStatus().isCreated();

        get(it.owner(), "/api/v1/variants/" + it.variantId() + "/stock").expectBody()
                .jsonPath("$.length()").isEqualTo(2);
        Session cashier = inviteAndAccept(it.owner(), "CASHIER", branch);
        get(cashier, "/api/v1/variants/" + it.variantId() + "/stock").expectBody()
                .jsonPath("$.length()").isEqualTo(1).jsonPath("$[0].storeId").isEqualTo(branch);

        String ledger = "/api/v1/stores/" + it.storeId() + "/movements";
        get(it.owner(), ledger).expectBody().jsonPath("$.totalElements").isEqualTo(2)
                .jsonPath("$.items[0].type").isEqualTo("ADJUSTMENT")
                .jsonPath("$.items[0].createdByName").isEqualTo("Owner Inv Nine");
        get(it.owner(), ledger + "?type=OPENING").expectBody().jsonPath("$.totalElements").isEqualTo(1);
    }
}
