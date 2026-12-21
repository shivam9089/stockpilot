package com.stockpilot.sales;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;

class SalesTests extends SalesFixtures {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @Autowired ReservationExpiryJob expiryJob;

    @Test
    void checkoutSellsEarliestUnexpiredBatchesWithGstAndNumbersTheInvoice() {
        Shop s = shop("Sale One");
        stock(s.owner(), s.storeId(), s.variantId(), 5, "EXP", TODAY.minusDays(1));
        stock(s.owner(), s.storeId(), s.variantId(), 2, "SOON", TODAY.plusDays(10));
        stock(s.owner(), s.storeId(), s.variantId(), 10, "LATE", TODAY.plusDays(200));

        String order = checkoutOk(s.owner(), s.storeId(), sale(
                List.of(Map.of("variantId", s.variantId(), "qty", 3, "discount", 5.50)), List.of(cash(300))));

        assertThat(JsonPath.<String>read(order, "$.status")).isEqualTo("PAID");
        assertThat(JsonPath.<String>read(order, "$.invoiceNo")).matches("MAIN/\\d{4}/00001");
        assertThat(JsonPath.<Double>read(order, "$.itemsTotal")).isEqualTo(264.50);
        assertThat(JsonPath.<Double>read(order, "$.grandTotal")).isEqualTo(265.0);
        assertThat(JsonPath.<Double>read(order, "$.roundOff")).isEqualTo(0.50);
        assertThat(JsonPath.<Double>read(order, "$.cgstTotal")).isEqualTo(14.17);
        assertThat(JsonPath.<Double>read(order, "$.sgstTotal")).isEqualTo(14.17);
        assertThat(JsonPath.<Double>read(order, "$.subtotal")).isEqualTo(236.16);
        assertThat(JsonPath.<Boolean>read(order, "$.interstate")).isFalse();
        assertThat(JsonPath.<Double>read(order, "$.amountTendered")).isEqualTo(300.0);
        assertThat(JsonPath.<Double>read(order, "$.changeDue")).isEqualTo(35.0);
        assertThat(JsonPath.<List<Double>>read(order, "$.payments[*].amount")).containsExactly(265.0);
        // FEFO, skipping the expired batch: 2 from SOON, 1 from LATE
        assertThat(JsonPath.<List<String>>read(order, "$.lines[0].allocations[*].batchNo")).containsExactly("SOON", "LATE");
        assertThat(JsonPath.<List<Integer>>read(order, "$.lines[0].allocations[*].qty")).containsExactly(2, 1);
        assertThat(batchQty(s.storeId(), s.variantId(), "EXP")).isEqualTo(5);
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(14);
        assertThat(reserved(s.storeId(), s.variantId())).isZero();
        long orderId = id(order, "$.id");
        assertThat(jdbc.queryForObject("select count(*) from stock_movements where ref_type = 'SALE' and ref_id = ?",
                Integer.class, orderId)).isEqualTo(2);
        assertLedgerBalanced(s.storeId());

        String second = checkoutOk(s.owner(), s.storeId(), sale(List.of(line(s.variantId(), 1)), List.of(cash(90))));
        assertThat(JsonPath.<String>read(second, "$.invoiceNo")).endsWith("/00002");

        // 8 sellable units left (5 more are on hand but expired): can't sell 10.
        checkout(s.owner(), s.storeId(), newKey(), sale(List.of(line(s.variantId(), 10)), List.of(cash(900))))
                .expectStatus().isEqualTo(409).expectBody()
                .jsonPath("$.code").isEqualTo("OUT_OF_STOCK")
                .jsonPath("$.available").isEqualTo(8)
                .jsonPath("$.variantId").isEqualTo(s.variantId());
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(13);
        assertLedgerBalanced(s.storeId());
    }

    @Test
    void customerFromAnotherStatePaysIgst() {
        Shop s = shop("Sale Two");
        patch(s.owner(), "/api/v1/stores/" + s.storeId(), Map.of("gstin", "29ABCDE1234F1Z5")).expectStatus().isOk();
        stock(s.owner(), s.storeId(), s.variantId(), 10, "B1", TODAY.plusDays(100));

        String inter = checkoutOk(s.owner(), s.storeId(), Map.of("customer", Map.of("name", "Mehta Traders",
                "gstin", "27AAAPL1234C1Z5"), "lines", List.of(line(s.variantId(), 3)), "payments", List.of(cash(270))));
        assertThat(JsonPath.<Boolean>read(inter, "$.interstate")).isTrue();
        assertThat(JsonPath.<String>read(inter, "$.placeOfSupply")).isEqualTo("27");
        assertThat(JsonPath.<Double>read(inter, "$.igstTotal")).isEqualTo(28.93);
        assertThat(JsonPath.<Double>read(inter, "$.cgstTotal")).isEqualTo(0.0);

        String intra = checkoutOk(s.owner(), s.storeId(), Map.of("customer", Map.of("gstin", "29AAAPL1234C1Z5"),
                "lines", List.of(line(s.variantId(), 3)), "payments", List.of(cash(270))));
        assertThat(JsonPath.<Boolean>read(intra, "$.interstate")).isFalse();
        assertThat(JsonPath.<Double>read(intra, "$.cgstTotal")).isEqualTo(14.46);
    }

    @Test
    void paymentsMustCoverTheBillAndOnlyCashGetsChange() {
        Shop s = shop("Sale Three");
        stock(s.owner(), s.storeId(), s.variantId(), 10, "B1", TODAY.plusDays(100));

        checkout(s.owner(), s.storeId(), newKey(), sale(List.of(line(s.variantId(), 3)), List.of(cash(200))))
                .expectStatus().isBadRequest().expectBody().jsonPath("$.code").isEqualTo("PAYMENT_SHORT")
                .jsonPath("$.due").isEqualTo(70.0);
        checkout(s.owner(), s.storeId(), newKey(), sale(List.of(line(s.variantId(), 3)),
                List.of(Map.of("method", "CARD", "amount", 300)))).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("PAYMENT_EXCEEDS_TOTAL");
        // Nothing of the failed attempts survives: no order, no stock change, no hold.
        assertThat(jdbc.queryForObject("select count(*) from sales_orders where store_id = ?", Integer.class, s.storeId()))
                .isZero();
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(10);
        assertThat(reserved(s.storeId(), s.variantId())).isZero();

        String split = checkoutOk(s.owner(), s.storeId(), sale(List.of(line(s.variantId(), 3)),
                List.of(Map.of("method", "UPI", "amount", 200, "reference", "UPI-881"), cash(100))));
        assertThat(JsonPath.<Double>read(split, "$.changeDue")).isEqualTo(30.0);
        assertThat(JsonPath.<List<String>>read(split, "$.payments[*].method")).containsExactly("UPI", "CASH");
        assertThat(JsonPath.<List<Double>>read(split, "$.payments[*].amount")).containsExactly(200.0, 70.0);

        checkout(s.owner(), s.storeId(), newKey(), sale(List.of(Map.of("variantId", s.variantId(), "qty", 1,
                "discount", 95)), List.of(cash(1)))).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("DISCOUNT_TOO_HIGH");
        checkout(s.owner(), s.storeId(), newKey(), sale(List.of(line(s.variantId(), 1), line(s.variantId(), 2)),
                List.of(cash(270)))).expectStatus().isBadRequest().expectBody().jsonPath("$.code").isEqualTo("DUPLICATE_LINE");
    }

    @Test
    void idempotencyKeyReplaysTheSameSaleAndRejectsADifferentOne() throws Exception {
        Shop s = shop("Sale Four");
        stock(s.owner(), s.storeId(), s.variantId(), 50, "B1", TODAY.plusDays(100));
        Object body = sale(List.of(line(s.variantId(), 2)), List.of(cash(180)));

        checkout(s.owner(), s.storeId(), null, body).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REQUIRED");

        String key = newKey();
        var first = checkout(s.owner(), s.storeId(), key, body).expectStatus().isCreated()
                .expectHeader().valueEquals("Idempotent-Replayed", "false").expectBody(String.class).returnResult();
        var again = checkout(s.owner(), s.storeId(), key, body).expectStatus().isCreated()
                .expectHeader().valueEquals("Idempotent-Replayed", "true").expectBody(String.class).returnResult();
        assertThat(id(again.getResponseBody(), "$.id")).isEqualTo(id(first.getResponseBody(), "$.id"));
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(48);

        checkout(s.owner(), s.storeId(), key, sale(List.of(line(s.variantId(), 3)), List.of(cash(270))))
                .expectStatus().isEqualTo(422).expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_CONFLICT");

        // Ten taps on "Pay" at once with the same key: one sale.
        String burstKey = newKey();
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return body(checkout(s.owner(), s.storeId(), burstKey, body), 201);
            }));
        }
        go.countDown();
        Set<Long> ids = new HashSet<>();
        for (Future<String> f : results) ids.add(id(f.get(), "$.id"));
        pool.shutdown();
        assertThat(ids).hasSize(1);
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(46);
        assertLedgerBalanced(s.storeId());
    }

    @Test
    void heldBillsReserveStockUntilPaidCancelledOrExpired() {
        Shop s = shop("Sale Five");
        stock(s.owner(), s.storeId(), s.variantId(), 10, "B1", TODAY.plusDays(100));
        String ordersUri = "/api/v1/stores/" + s.storeId() + "/orders";

        String held = body(post(s.owner(), ordersUri, Map.of("lines", List.of(line(s.variantId(), 4)), "hold", true)), 201);
        assertThat(JsonPath.<String>read(held, "$.status")).isEqualTo("RESERVED");
        assertThat(JsonPath.<String>read(held, "$.reservedUntil")).isNotNull();
        assertThat(JsonPath.<String>read(held, "$.invoiceNo")).isNull();
        assertThat(reserved(s.storeId(), s.variantId())).isEqualTo(4);
        assertThat(JsonPath.<Integer>read(body(get(s.owner(), "/api/v1/stores/" + s.storeId() + "/stock/" + s.variantId()), 200),
                "$.item.available")).isEqualTo(6);
        // Only 6 are free now
        post(s.owner(), ordersUri, Map.of("lines", List.of(line(s.variantId(), 7)), "hold", true))
                .expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("OUT_OF_STOCK");

        String paid = body(post(s.owner(), "/api/v1/orders/" + id(held, "$.id") + "/pay",
                Map.of("payments", List.of(cash(360)))), 200);
        assertThat(JsonPath.<String>read(paid, "$.status")).isEqualTo("PAID");
        assertThat(reserved(s.storeId(), s.variantId())).isZero();
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(6);

        String toCancel = body(post(s.owner(), ordersUri, Map.of("lines", List.of(line(s.variantId(), 2)), "hold", true)), 201);
        long cancelId = id(toCancel, "$.id");
        String cancelled = body(post(s.owner(), "/api/v1/orders/" + cancelId + "/cancel", Map.of("reason", "Changed mind")), 200);
        assertThat(JsonPath.<String>read(cancelled, "$.status")).isEqualTo("CANCELLED");
        assertThat(JsonPath.<String>read(cancelled, "$.cancelReason")).isEqualTo("Changed mind");
        assertThat(reserved(s.storeId(), s.variantId())).isZero();
        post(s.owner(), "/api/v1/orders/" + cancelId + "/pay", Map.of("payments", List.of(cash(180))))
                .expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("INVALID_STATE_TRANSITION");
        post(s.owner(), "/api/v1/orders/" + cancelId + "/cancel", Map.of()).expectStatus().isEqualTo(409);

        String stale = body(post(s.owner(), ordersUri, Map.of("lines", List.of(line(s.variantId(), 3)), "hold", true)), 201);
        jdbc.update("update sales_orders set reserved_at = now() - interval '20 minutes' where id = ?", id(stale, "$.id"));
        assertThat(expiryJob.sweep()).isGreaterThanOrEqualTo(1);
        String expired = body(get(s.owner(), "/api/v1/orders/" + id(stale, "$.id")), 200);
        assertThat(JsonPath.<String>read(expired, "$.status")).isEqualTo("CANCELLED");
        assertThat(JsonPath.<String>read(expired, "$.cancelReason")).isEqualTo("Reservation expired");
        assertThat(reserved(s.storeId(), s.variantId())).isZero();

        // A plain draft holds nothing; paying it reserves and sells in one go.
        String draft = body(post(s.owner(), ordersUri, Map.of("lines", List.of(line(s.variantId(), 1)))), 201);
        assertThat(JsonPath.<String>read(draft, "$.status")).isEqualTo("DRAFT");
        assertThat(reserved(s.storeId(), s.variantId())).isZero();
        String paidDraft = body(post(s.owner(), "/api/v1/orders/" + id(draft, "$.id") + "/pay",
                Map.of("payments", List.of(cash(90)))), 200);
        assertThat(JsonPath.<String>read(paidDraft, "$.status")).isEqualTo("PAID");
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(5);
        assertLedgerBalanced(s.storeId());
    }

    @Test
    void returnsGoBackIntoTheBatchesTheyCameFrom() {
        Shop s = shop("Sale Six");
        Session cashier = inviteAndAccept(s.owner(), "CASHIER", s.storeId());
        stock(s.owner(), s.storeId(), s.variantId(), 2, "A", TODAY.plusDays(10));
        stock(s.owner(), s.storeId(), s.variantId(), 5, "B", TODAY.plusDays(100));

        String order = checkoutOk(cashier, s.storeId(), sale(List.of(line(s.variantId(), 4)), List.of(cash(360))));
        long orderId = id(order, "$.id"), lineId = id(order, "$.lines[0].id");
        String returnsUri = "/api/v1/orders/" + orderId + "/returns";

        String partial = body(post(cashier, returnsUri, Map.of("lines", List.of(Map.of("lineId", lineId, "qty", 1)),
                "refundMethod", "CASH", "reason", "Wrong flavour")), 201);
        assertThat(JsonPath.<String>read(partial, "$.status")).isEqualTo("PARTIALLY_RETURNED");
        assertThat(JsonPath.<Double>read(partial, "$.refundedTotal")).isEqualTo(90.0);
        assertThat(JsonPath.<List<String>>read(partial, "$.payments[*].kind")).containsExactly("PAYMENT", "REFUND");
        assertThat(batchQty(s.storeId(), s.variantId(), "B")).isEqualTo(4); // latest-expiry batch first
        assertThat(batchQty(s.storeId(), s.variantId(), "A")).isZero();

        post(cashier, returnsUri, Map.of("lines", List.of(Map.of("lineId", lineId, "qty", 4)), "refundMethod", "CASH"))
                .expectStatus().isBadRequest().expectBody().jsonPath("$.code").isEqualTo("RETURN_EXCEEDS_SOLD");

        // Two days later the cashier can't take a return any more; a manager (here the owner) can.
        jdbc.update("update sales_orders set paid_at = paid_at - interval '2 days' where id = ?", orderId);
        Map<String, Object> rest = Map.of("lines", List.of(Map.of("lineId", lineId, "qty", 3)), "refundMethod", "UPI");
        post(cashier, returnsUri, rest).expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("MANAGER_REQUIRED");
        String full = body(post(s.owner(), returnsUri, rest), 201);
        assertThat(JsonPath.<String>read(full, "$.status")).isEqualTo("RETURNED");
        assertThat(JsonPath.<Double>read(full, "$.refundedTotal")).isEqualTo(360.0);
        assertThat(JsonPath.<List<Object>>read(full, "$.returns")).hasSize(2);
        assertThat(batchQty(s.storeId(), s.variantId(), "A")).isEqualTo(2);
        assertThat(batchQty(s.storeId(), s.variantId(), "B")).isEqualTo(5);
        post(s.owner(), returnsUri, rest).expectStatus().isEqualTo(409);
        assertLedgerBalanced(s.storeId());
    }

    @Test
    void onlyManagersCancelPaidBillsAndEverythingGoesBack() {
        Shop s = shop("Sale Seven");
        Session cashier = inviteAndAccept(s.owner(), "CASHIER", s.storeId());
        stock(s.owner(), s.storeId(), s.variantId(), 5, "B1", TODAY.plusDays(100));
        stock(s.owner(), s.storeId(), s.variant2Id(), 5, "C1", TODAY.plusDays(100));
        String order = checkoutOk(cashier, s.storeId(), sale(List.of(line(s.variantId(), 2), line(s.variant2Id(), 1)),
                List.of(Map.of("method", "CARD", "amount", 270, "reference", "TXN1"))));
        long orderId = id(order, "$.id");

        post(cashier, "/api/v1/orders/" + orderId + "/cancel", Map.of()).expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("MANAGER_REQUIRED");
        String cancelled = body(post(s.owner(), "/api/v1/orders/" + orderId + "/cancel", Map.of("reason", "Billing error")), 200);
        assertThat(JsonPath.<String>read(cancelled, "$.status")).isEqualTo("CANCELLED");
        assertThat(JsonPath.<String>read(cancelled, "$.invoiceNo")).isNotNull(); // the number is used, never reused
        assertThat(JsonPath.<List<String>>read(cancelled, "$.payments[*].kind")).containsExactly("PAYMENT", "REFUND");
        assertThat(onHand(s.owner(), s.storeId(), s.variantId())).isEqualTo(5);
        assertThat(onHand(s.owner(), s.storeId(), s.variant2Id())).isEqualTo(5);
        assertLedgerBalanced(s.storeId());
    }

    @Test
    void invoicePdfOnlyForPaidBills() {
        Shop s = shop("Sale Eight");
        stock(s.owner(), s.storeId(), s.variantId(), 5, "B1", TODAY.plusDays(100));
        String draft = body(post(s.owner(), "/api/v1/stores/" + s.storeId() + "/orders",
                Map.of("lines", List.of(line(s.variantId(), 1)))), 201);
        get(s.owner(), "/api/v1/orders/" + id(draft, "$.id") + "/invoice.pdf").expectStatus().isEqualTo(409);

        String paid = checkoutOk(s.owner(), s.storeId(), Map.of("customer", Map.of("name", "Asha", "phone", "9876543210"),
                "lines", List.of(line(s.variantId(), 2)), "payments", List.of(cash(200))));
        byte[] pdf = http.get().uri("/api/v1/orders/" + id(paid, "$.id") + "/invoice.pdf")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.owner().accessToken()).exchange()
                .expectStatus().isOk().expectHeader().contentType("application/pdf")
                .expectBody(byte[].class).returnResult().getResponseBody();
        assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
        assertThat(pdf.length).isGreaterThan(1000);
    }

    @Test
    void orderListSummaryAndAccess() {
        Shop s = shop("Sale Nine");
        stock(s.owner(), s.storeId(), s.variantId(), 20, "B1", TODAY.plusDays(100));
        String a = checkoutOk(s.owner(), s.storeId(), Map.of("customer", Map.of("name", "Ravi Kumar"),
                "lines", List.of(line(s.variantId(), 1)), "payments", List.of(cash(100))));
        checkoutOk(s.owner(), s.storeId(), sale(List.of(line(s.variantId(), 2)), List.of(Map.of("method", "UPI", "amount", 180))));
        post(s.owner(), "/api/v1/stores/" + s.storeId() + "/orders", Map.of("lines", List.of(line(s.variantId(), 1)), "hold", true))
                .expectStatus().isCreated();

        String base = "/api/v1/stores/" + s.storeId();
        String all = body(get(s.owner(), base + "/orders"), 200);
        assertThat(JsonPath.<Integer>read(all, "$.totalElements")).isEqualTo(3);
        assertThat(JsonPath.<List<String>>read(all, "$.items[*].status")).containsExactly("RESERVED", "PAID", "PAID");
        assertThat(JsonPath.<Integer>read(body(get(s.owner(), base + "/orders?status=PAID"), 200), "$.totalElements")).isEqualTo(2);
        String byName = body(get(s.owner(), base + "/orders?q=ravi"), 200);
        assertThat(JsonPath.<List<Integer>>read(byName, "$.items[*].id")).containsExactly((int) id(a, "$.id"));
        String byInvoice = body(get(s.owner(), base + "/orders?q=" + JsonPath.<String>read(a, "$.invoiceNo")), 200);
        assertThat(JsonPath.<Integer>read(byInvoice, "$.totalElements")).isEqualTo(1);

        String summary = body(get(s.owner(), base + "/sales/summary"), 200);
        assertThat(JsonPath.<Integer>read(summary, "$.orders")).isEqualTo(2);
        assertThat(JsonPath.<Double>read(summary, "$.net")).isEqualTo(270.0);
        assertThat(JsonPath.<Double>read(summary, "$.cash")).isEqualTo(90.0);
        assertThat(JsonPath.<Double>read(summary, "$.upi")).isEqualTo(180.0);
        assertThat(JsonPath.<Integer>read(summary, "$.heldOrders")).isEqualTo(1);

        long other = createStore(s.owner(), "OTH");
        Session cashierElsewhere = inviteAndAccept(s.owner(), "CASHIER", other);
        get(cashierElsewhere, "/api/v1/orders/" + id(a, "$.id")).expectStatus().isForbidden();
        get(cashierElsewhere, base + "/orders").expectStatus().isForbidden();
        Session stranger = register("Sale Nine B");
        get(stranger, "/api/v1/orders/" + id(a, "$.id")).expectStatus().isNotFound();
        checkout(stranger, s.storeId(), newKey(), sale(List.of(line(s.variantId(), 1)), List.of(cash(90))))
                .expectStatus().isNotFound();
    }
}
