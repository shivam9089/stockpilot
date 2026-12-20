package com.stockpilot.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.support.IntegrationTest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TransferTests extends IntegrationTest {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    /** Warehouse WH (stocked) and outlet MAIN, each with its own manager. */
    private record Chain(Session owner, long outlet, long warehouse, long variant, Session whManager, Session outletManager) {}

    private Chain chain(String org) {
        Session owner = register(org);
        long outlet = owner.firstStoreId();
        long wh = createStore(owner, "WH");
        long v = id(createProduct(owner, org + " Drops", true, sku("TR")), "$.variants[0].id");
        stock(owner, wh, v, 5, "EXP", TODAY.minusDays(1));
        stock(owner, wh, v, 10, "SOON", TODAY.plusDays(30));
        stock(owner, wh, v, 20, "LATE", TODAY.plusDays(300));
        return new Chain(owner, outlet, wh, v, inviteAndAccept(owner, "MANAGER", wh), inviteAndAccept(owner, "MANAGER", outlet));
    }

    private String request(Session who, Chain c, int qty) {
        return body(post(who, "/api/v1/transfers", Map.of("fromStoreId", c.warehouse(), "toStoreId", c.outlet(),
                "note", "Weekend top-up", "lines", List.of(Map.of("variantId", c.variant(), "qty", qty)))), 201);
    }

    @Test
    void warehouseToOutletWithBatchesExpiryAndTransitShortfall() {
        Chain c = chain("Tr One");
        String t = request(c.outletManager(), c, 15);
        long id = id(t, "$.id"), lineId = id(t, "$.lines[0].id");
        String base = "/api/v1/transfers/" + id;
        assertThat(JsonPath.<String>read(t, "$.status")).isEqualTo("REQUESTED");
        assertThat(JsonPath.<String>read(t, "$.number")).matches("TR/WH/\\d{4}/0001");
        assertThat(JsonPath.<List<String>>read(t, "$.actions")).containsExactly("CANCEL");
        assertThat(JsonPath.<List<String>>read(body(get(c.whManager(), base), 200), "$.actions"))
                .containsExactly("APPROVE", "REJECT", "CANCEL");

        post(c.outletManager(), base + "/approve", Map.of()).expectStatus().isForbidden();
        post(c.whManager(), base + "/approve", Map.of()).expectStatus().isOk();
        post(c.outletManager(), base + "/dispatch", Map.of()).expectStatus().isForbidden();

        // Only 12 of the 15 go out: earliest unexpired first (SOON 10, LATE 2); EXP stays behind.
        String dispatched = body(post(c.whManager(), base + "/dispatch",
                Map.of("lines", List.of(Map.of("lineId", lineId, "qty", 12)), "note", "Van 2")), 200);
        assertThat(JsonPath.<String>read(dispatched, "$.status")).isEqualTo("IN_TRANSIT");
        assertThat(JsonPath.<List<String>>read(dispatched, "$.lines[0].batches[*].batchNo")).containsExactly("SOON", "LATE");
        assertThat(JsonPath.<List<Integer>>read(dispatched, "$.lines[0].batches[*].qtySent")).containsExactly(10, 2);
        assertThat(onHand(c.owner(), c.warehouse(), c.variant())).isEqualTo(23);
        assertThat(batchQty(c.warehouse(), c.variant(), "EXP")).isEqualTo(5);
        post(c.whManager(), base + "/receive", Map.of()).expectStatus().isForbidden();
        post(c.outletManager(), base + "/cancel", Map.of()).expectStatus().isEqualTo(409); // it already left

        // One unit broke on the way.
        String received = body(post(c.outletManager(), base + "/receive",
                Map.of("lines", List.of(Map.of("lineId", lineId, "qty", 11)))), 200);
        assertThat(JsonPath.<String>read(received, "$.status")).isEqualTo("RECEIVED");
        assertThat(JsonPath.<Integer>read(received, "$.lines[0].shortfall")).isEqualTo(1);
        assertThat(JsonPath.<List<Integer>>read(received, "$.lines[0].batches[*].qtyReceived")).containsExactly(10, 1);
        assertThat(onHand(c.owner(), c.outlet(), c.variant())).isEqualTo(11);
        assertThat(batchQty(c.outlet(), c.variant(), "SOON")).isEqualTo(10);
        assertThat(jdbc.queryForObject("select expiry_date from batches where store_id = ? and variant_id = ? and batch_no = 'LATE'",
                LocalDate.class, c.outlet(), c.variant())).isEqualTo(TODAY.plusDays(300)); // expiry travels with the batch
        assertThat(JsonPath.<List<String>>read(received, "$.activity[*].action"))
                .containsExactly("REQUESTED", "APPROVED", "DISPATCHED", "RECEIVED");
        assertThat(JsonPath.<String>read(received, "$.activity[3].detail")).isEqualTo("11 of 12 units, 1 short");
        assertThat(JsonPath.<List<String>>read(received, "$.actions")).isEmpty();
        assertLedgerBalanced(c.warehouse());
        assertLedgerBalanced(c.outlet());

        String inbox = body(get(c.outletManager(), "/api/v1/stores/" + c.outlet() + "/transfers?direction=IN"), 200);
        assertThat(JsonPath.<List<Integer>>read(inbox, "$.items[*].qtyReceived")).containsExactly(11);
        assertThat(JsonPath.<Integer>read(body(get(c.outletManager(), "/api/v1/stores/" + c.outlet() + "/transfers?direction=OUT"),
                200), "$.totalElements")).isZero();
    }

    @Test
    void rejectCancelAndInvalidMoves() {
        Chain c = chain("Tr Two");
        long rejected = id(request(c.outletManager(), c, 3), "$.id");
        String r = body(post(c.owner(), "/api/v1/transfers/" + rejected + "/reject", Map.of("reason", "Needed here")), 200);
        assertThat(JsonPath.<String>read(r, "$.status")).isEqualTo("REJECTED");
        assertThat(JsonPath.<String>read(r, "$.closedReason")).isEqualTo("Needed here");
        post(c.whManager(), "/api/v1/transfers/" + rejected + "/dispatch", Map.of()).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_STATE_TRANSITION");

        long notApproved = id(request(c.whManager(), c, 3), "$.id");
        post(c.whManager(), "/api/v1/transfers/" + notApproved + "/dispatch", Map.of()).expectStatus().isEqualTo(409);
        post(c.outletManager(), "/api/v1/transfers/" + notApproved + "/cancel", Map.of()).expectStatus().isOk();

        // More than the warehouse can send (30 sellable): nothing moves, still APPROVED.
        long tooMuch = id(request(c.outletManager(), c, 31), "$.id");
        post(c.whManager(), "/api/v1/transfers/" + tooMuch + "/approve", Map.of()).expectStatus().isOk();
        post(c.whManager(), "/api/v1/transfers/" + tooMuch + "/dispatch", Map.of()).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("INSUFFICIENT_STOCK");
        assertThat(JsonPath.<String>read(body(get(c.owner(), "/api/v1/transfers/" + tooMuch), 200), "$.status")).isEqualTo("APPROVED");
        assertThat(onHand(c.owner(), c.warehouse(), c.variant())).isEqualTo(35);

        post(c.owner(), "/api/v1/transfers", Map.of("fromStoreId", c.outlet(), "toStoreId", c.outlet(),
                "lines", List.of(Map.of("variantId", c.variant(), "qty", 1)))).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("SAME_STORE");
        long third = createStore(c.owner(), "TH");
        Session outsider = inviteAndAccept(c.owner(), "MANAGER", third);
        post(outsider, "/api/v1/transfers", Map.of("fromStoreId", c.warehouse(), "toStoreId", c.outlet(),
                "lines", List.of(Map.of("variantId", c.variant(), "qty", 1)))).expectStatus().isForbidden();
        get(outsider, "/api/v1/transfers/" + tooMuch).expectStatus().isForbidden();
        // ...but can see every store's name, to pick the other side of a transfer.
        assertThat(JsonPath.<List<String>>read(body(get(outsider, "/api/v1/stores/directory"), 200), "$[*].code"))
                .containsExactlyInAnyOrder("MAIN", "WH", "TH");
        Session cashier = inviteAndAccept(c.owner(), "CASHIER", c.outlet());
        get(cashier, "/api/v1/stores/" + c.outlet() + "/transfers").expectStatus().isForbidden();
        get(cashier, "/api/v1/stores/directory").expectStatus().isForbidden();
    }
}
