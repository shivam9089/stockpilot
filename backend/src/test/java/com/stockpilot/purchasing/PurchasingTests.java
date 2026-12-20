package com.stockpilot.purchasing;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.support.IntegrationTest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class PurchasingTests extends IntegrationTest {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    /** Owner, a supplier with an email, a tracked product (A) and an untracked one (B). */
    private record Setup(Session owner, long storeId, long supplierId, String supplierEmail, long tracked, long untracked) {}

    private Setup setup(String org) {
        Session owner = register(org);
        String email = uniqueEmail("supplier");
        long supplier = id(body(post(owner, "/api/v1/suppliers", Map.of("name", org + " Distributors", "email", email)), 201), "$.id");
        long a = id(createProduct(owner, org + " Syrup", true, sku("PA")), "$.variants[0].id");
        long b = id(createProduct(owner, org + " Bandage", false, sku("PB")), "$.variants[0].id");
        return new Setup(owner, owner.firstStoreId(), supplier, email, a, b);
    }

    private String createPo(Setup s) {
        return body(post(s.owner(), "/api/v1/stores/" + s.storeId() + "/purchase-orders", Map.of(
                "supplierId", s.supplierId(), "expectedDate", TODAY.plusDays(3).toString(),
                "lines", List.of(Map.of("variantId", s.tracked(), "qty", 10, "unitCost", 50),
                        Map.of("variantId", s.untracked(), "qty", 5)))), 201);
    }

    private static Map<String, Object> rl(long lineId, int qty, String batchNo, LocalDate expiry) {
        return batchNo == null ? Map.of("lineId", lineId, "qty", qty)
                : Map.of("lineId", lineId, "qty", qty, "batchNo", batchNo, "expiryDate", expiry.toString());
    }

    @Test
    void draftSendAndPartialDeliveriesBecomeBatchesAndLedgerEntries() {
        Setup s = setup("Po One");
        String po = createPo(s);
        long poId = id(po, "$.id"), lineA = id(po, "$.lines[0].id"), lineB = id(po, "$.lines[1].id");
        assertThat(JsonPath.<String>read(po, "$.status")).isEqualTo("DRAFT");
        assertThat(JsonPath.<String>read(po, "$.number")).matches("PO/MAIN/\\d{4}/0001");
        assertThat(JsonPath.<Double>read(po, "$.totalCost")).isEqualTo(800.0); // 10 × 50 + 5 × 60 (catalog cost)
        String receipts = "/api/v1/purchase-orders/" + poId + "/receipts";

        post(s.owner(), receipts, Map.of("lines", List.of(rl(lineB, 1, null, null)))).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_STATE_TRANSITION");

        String sent = body(post(s.owner(), "/api/v1/purchase-orders/" + poId + "/send", Map.of()), 200);
        assertThat(JsonPath.<String>read(sent, "$.status")).isEqualTo("SENT");
        var mails = mail.to(s.supplierEmail());
        assertThat(mails).hasSize(1);
        assertThat(mails.getFirst().attachments()).hasSize(1);
        assertThat(new String(mails.getFirst().attachments().getFirst().bytes(), 0, 5)).isEqualTo("%PDF-");

        // Validation: tracked items need batch + expiry, nothing expired, no more than ordered.
        post(s.owner(), receipts, Map.of("lines", List.of(rl(lineA, 2, null, null)))).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("BATCH_REQUIRED");
        post(s.owner(), receipts, Map.of("lines", List.of(rl(lineA, 2, "OLD", TODAY.minusDays(1))))).expectStatus()
                .isBadRequest().expectBody().jsonPath("$.code").isEqualTo("EXPIRED_ON_ARRIVAL");
        post(s.owner(), receipts, Map.of("lines", List.of(rl(lineA, 6, "L1", TODAY.plusDays(200)),
                rl(lineA, 5, "L2", TODAY.plusDays(100))))).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("RECEIPT_EXCEEDS_ORDERED");

        // First delivery: A in two batches, all of B.
        String partial = body(post(s.owner(), receipts, Map.of("supplierInvoiceNo", "SINV-77", "lines", List.of(
                rl(lineA, 4, "L1", TODAY.plusDays(200)), rl(lineA, 2, "L2", TODAY.plusDays(100)), rl(lineB, 5, null, null)))), 201);
        assertThat(JsonPath.<String>read(partial, "$.status")).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(JsonPath.<List<Integer>>read(partial, "$.lines[*].qtyReceived")).containsExactly(6, 5);
        assertThat(JsonPath.<List<String>>read(partial, "$.receipts[0].lines[*].batchNo")).containsExactlyInAnyOrder("L1", "L2", "-");
        assertThat(onHand(s.owner(), s.storeId(), s.tracked())).isEqualTo(6);
        assertThat(onHand(s.owner(), s.storeId(), s.untracked())).isEqualTo(5);
        assertThat(batchQty(s.storeId(), s.tracked(), "L2")).isEqualTo(2);
        assertThat(jdbc.queryForObject("select cost_price from batches where store_id = ? and variant_id = ? and batch_no = 'L1'",
                Double.class, s.storeId(), s.tracked())).isEqualTo(50.0); // the PO's cost, not the catalog's

        String done = body(post(s.owner(), receipts, Map.of("lines", List.of(rl(lineA, 4, "L1", TODAY.plusDays(200))))), 201);
        assertThat(JsonPath.<String>read(done, "$.status")).isEqualTo("RECEIVED");
        assertThat(batchQty(s.storeId(), s.tracked(), "L1")).isEqualTo(8);
        assertThat(JsonPath.<List<String>>read(done, "$.activity[*].action")).containsExactly("CREATED", "SENT", "RECEIVED", "RECEIVED");
        assertThat(JsonPath.<String>read(done, "$.activity[2].detail")).contains("11 units").contains("SINV-77");
        assertThat(jdbc.queryForObject("select count(*) from stock_movements where store_id = ? and type = 'PURCHASE_RECEIPT'",
                Integer.class, s.storeId())).isEqualTo(4);
        post(s.owner(), "/api/v1/purchase-orders/" + poId + "/cancel", Map.of()).expectStatus().isEqualTo(409);
        assertLedgerBalanced(s.storeId());

        byte[] pdf = http.get().uri("/api/v1/purchase-orders/" + poId + "/pdf")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.owner().accessToken()).exchange()
                .expectStatus().isOk().expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
    }

    @Test
    void draftsAreEditedWithTheirVersionOnly() {
        Setup s = setup("Po Two");
        String po = createPo(s);
        long poId = id(po, "$.id");
        long version = ((Number) JsonPath.read(po, "$.version")).longValue();
        Map<String, Object> edit = Map.of("version", version, "supplierId", s.supplierId(), "note", "Urgent",
                "lines", List.of(Map.of("variantId", s.tracked(), "qty", 20, "unitCost", 45)));

        String edited = body(http.put().uri("/api/v1/purchase-orders/" + poId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.owner().accessToken())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(edit).exchange(), 200);
        assertThat(JsonPath.<List<Integer>>read(edited, "$.lines[*].qtyOrdered")).containsExactly(20);
        assertThat(JsonPath.<Double>read(edited, "$.totalCost")).isEqualTo(900.0);
        assertThat(((Number) JsonPath.read(edited, "$.version")).longValue()).isGreaterThan(version);

        // Same (now stale) version again → someone else's edit would be lost: refuse.
        http.put().uri("/api/v1/purchase-orders/" + poId).header(HttpHeaders.AUTHORIZATION, "Bearer " + s.owner().accessToken())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(edit).exchange()
                .expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("CONCURRENT_UPDATE");

        post(s.owner(), "/api/v1/purchase-orders/" + poId + "/send", Map.of()).expectStatus().isOk();
        long v2 = ((Number) JsonPath.read(body(get(s.owner(), "/api/v1/purchase-orders/" + poId), 200), "$.version")).longValue();
        http.put().uri("/api/v1/purchase-orders/" + poId).header(HttpHeaders.AUTHORIZATION, "Bearer " + s.owner().accessToken())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(Map.of("version", v2, "supplierId", s.supplierId(), "lines", List.of(Map.of("variantId", s.tracked(), "qty", 1))))
                .exchange().expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("PO_NOT_EDITABLE");
    }

    @Test
    void cancelBeforeDeliveryCloseShortAfter() {
        Setup s = setup("Po Three");
        long draft = id(createPo(s), "$.id");
        String cancelled = body(post(s.owner(), "/api/v1/purchase-orders/" + draft + "/cancel", Map.of("reason", "Wrong supplier")), 200);
        assertThat(JsonPath.<String>read(cancelled, "$.status")).isEqualTo("CANCELLED");
        assertThat(JsonPath.<String>read(cancelled, "$.closeReason")).isEqualTo("Wrong supplier");

        String po = createPo(s);
        long poId = id(po, "$.id");
        post(s.owner(), "/api/v1/purchase-orders/" + poId + "/send", Map.of()).expectStatus().isOk();
        post(s.owner(), "/api/v1/purchase-orders/" + poId + "/receipts",
                Map.of("lines", List.of(rl(id(po, "$.lines[1].id"), 2, null, null)))).expectStatus().isCreated();
        String closed = body(post(s.owner(), "/api/v1/purchase-orders/" + poId + "/cancel", Map.of("reason", "Out of stock at supplier")), 200);
        assertThat(JsonPath.<String>read(closed, "$.status")).isEqualTo("CLOSED");
        assertThat(onHand(s.owner(), s.storeId(), s.untracked())).isEqualTo(2); // what arrived stays

        String list = body(get(s.owner(), "/api/v1/stores/" + s.storeId() + "/purchase-orders"), 200);
        assertThat(JsonPath.<List<String>>read(list, "$.items[*].status")).containsExactly("CLOSED", "CANCELLED");
        assertThat(JsonPath.<Integer>read(list, "$.items[0].qtyReceived")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(body(get(s.owner(), "/api/v1/stores/" + s.storeId() + "/purchase-orders?open=true"), 200),
                "$.totalElements")).isZero();
    }

    @Test
    void onlyManagersOfTheStore() {
        Setup s = setup("Po Four");
        long poId = id(createPo(s), "$.id");
        long other = createStore(s.owner(), "WH");
        Session cashier = inviteAndAccept(s.owner(), "CASHIER", s.storeId());
        Session otherManager = inviteAndAccept(s.owner(), "MANAGER", other);
        Session manager = inviteAndAccept(s.owner(), "MANAGER", s.storeId());

        get(cashier, "/api/v1/stores/" + s.storeId() + "/purchase-orders").expectStatus().isForbidden();
        get(otherManager, "/api/v1/purchase-orders/" + poId).expectStatus().isForbidden();
        post(otherManager, "/api/v1/purchase-orders/" + poId + "/send", Map.of()).expectStatus().isForbidden();
        post(manager, "/api/v1/purchase-orders/" + poId + "/send", Map.of()).expectStatus().isOk();
        get(register("Po Four B"), "/api/v1/purchase-orders/" + poId).expectStatus().isNotFound();
    }
}
