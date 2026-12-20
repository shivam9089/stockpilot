package com.stockpilot.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.common.events.DomainEvent;
import com.stockpilot.common.events.EventDispatcher;
import com.stockpilot.common.events.EventTypes;
import com.stockpilot.support.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/** Outbox → Kafka (Testcontainers) → idempotent consumers → alerts and emails. */
class EventsAndAlertsTests extends IntegrationTest {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired EventDispatcher dispatcher;

    private record Item(Session owner, long storeId, long variantId) {}

    /** Reorder level 10 (createProduct's default), 12 on hand. */
    private Item item(String org) {
        Session owner = register(org);
        long v = id(createProduct(owner, org + " Gel", false, sku("EV")), "$.variants[0].id");
        stock(owner, owner.firstStoreId(), v, 12, "-", TODAY.plusDays(100));
        return new Item(owner, owner.firstStoreId(), v);
    }

    private void sell(Item it, int qty) {
        http.post().uri("/api/v1/stores/" + it.storeId() + "/checkout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + it.owner().accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("lines", List.of(Map.of("variantId", it.variantId(), "qty", qty)),
                        "payments", List.of(Map.of("method", "CASH", "amount", 90 * qty))))
                .exchange().expectStatus().isCreated();
    }

    private String openAlerts(Item it) {
        return body(get(it.owner(), "/api/v1/stores/" + it.storeId() + "/alerts"), 200);
    }

    @Test
    void sellingBelowTheReorderLevelRaisesOneAlertAndEmailsAndRestockingClosesIt() throws Exception {
        Item it = item("Ev One");
        sell(it, 1); // 11 left: above the level, no alert
        sell(it, 2); // 9 left
        await().atMost(WAIT).untilAsserted(() ->
                assertThat(JsonPath.<List<String>>read(openAlerts(it), "$.items[*].type")).containsExactly("LOW_STOCK"));
        assertThat(JsonPath.<String>read(openAlerts(it), "$.items[0].message")).isEqualTo("Only 9 left (reorder level 10)");
        await().atMost(WAIT).untilAsserted(() -> assertThat(mail.to(it.owner().email()))
                .anyMatch(m -> m.subject().startsWith("Low stock in")));

        sell(it, 1); // 8 left: still low, still one alert (deduplicated), no second mail
        await().atMost(WAIT).until(() -> jdbc.queryForObject("select count(*) from outbox_events where org_id = ? and published_at is null",
                Integer.class, orgOf(it)) == 0);
        Thread.sleep(500);
        assertThat(JsonPath.<Integer>read(openAlerts(it), "$.totalElements")).isEqualTo(1);
        assertThat(mail.to(it.owner().email()).stream().filter(m -> m.subject().startsWith("Low stock"))).hasSize(1);
        String summary = body(get(it.owner(), "/api/v1/stores/" + it.storeId() + "/alerts/summary"), 200);
        assertThat(JsonPath.<Integer>read(summary, "$.lowStock")).isEqualTo(1);

        stock(it.owner(), it.storeId(), it.variantId(), 20, "-", TODAY.plusDays(100)); // back to 28
        await().atMost(WAIT).untilAsserted(() -> assertThat(JsonPath.<Integer>read(openAlerts(it), "$.totalElements")).isZero());
        String resolved = body(get(it.owner(), "/api/v1/stores/" + it.storeId() + "/alerts?status=RESOLVED"), 200);
        assertThat(JsonPath.<String>read(resolved, "$.items[0].resolution")).isEqualTo("Stock is back above the reorder level");
    }

    @Test
    void outboxRowsCommitWithTheChangeOrNotAtAll() {
        Item it = item("Ev Two");
        int before = outboxRows(it);
        // Fails (only 12): the sale rolls back, and so does its event.
        http.post().uri("/api/v1/stores/" + it.storeId() + "/checkout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + it.owner().accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("lines", List.of(Map.of("variantId", it.variantId(), "qty", 50)),
                        "payments", List.of(Map.of("method", "CASH", "amount", 4500))))
                .exchange().expectStatus().isEqualTo(409);
        assertThat(outboxRows(it)).isEqualTo(before);
        sell(it, 1);
        assertThat(outboxRows(it)).isEqualTo(before + 1);
        await().atMost(WAIT).until(() -> jdbc.queryForObject(
                "select count(*) from outbox_events where org_id = ? and published_at is null", Integer.class, orgOf(it)) == 0);
    }

    @Test
    void aRedeliveredEventIsHandledOnce() {
        Item it = item("Ev Three");
        sell(it, 3);
        await().atMost(WAIT).until(() -> JsonPath.<Integer>read(openAlerts(it), "$.totalElements") == 1);
        long alertId = ((Number) JsonPath.read(openAlerts(it), "$.items[0].id")).longValue();
        await().atMost(WAIT).until(() -> !mail.to(it.owner().email()).isEmpty());
        int mails = mail.to(it.owner().email()).size();

        // The same event twice (as Kafka may deliver it): the notifier sends once.
        DomainEvent again = new DomainEvent(UUID.randomUUID(), EventTypes.ALERT_RAISED, orgOf(it), Instant.now(),
                Map.of("alertId", alertId, "type", "LOW_STOCK", "storeId", it.storeId()));
        dispatcher.dispatch(again);
        dispatcher.dispatch(again);
        assertThat(mail.to(it.owner().email())).hasSize(mails + 1);
        assertThat(jdbc.queryForObject("select count(*) from processed_events where event_id = ?", Integer.class,
                again.eventId())).isEqualTo(1);
    }

    @Test
    void managersResolveAlertsCashiersCantSeeThem() {
        Item it = item("Ev Four");
        Session cashier = inviteAndAccept(it.owner(), "CASHIER", it.storeId());
        sell(it, 3);
        await().atMost(WAIT).until(() -> JsonPath.<Integer>read(openAlerts(it), "$.totalElements") == 1);
        long alertId = ((Number) JsonPath.read(openAlerts(it), "$.items[0].id")).longValue();

        get(cashier, "/api/v1/stores/" + it.storeId() + "/alerts").expectStatus().isForbidden();
        post(cashier, "/api/v1/alerts/" + alertId + "/resolve", Map.of()).expectStatus().isForbidden();
        String done = body(post(it.owner(), "/api/v1/alerts/" + alertId + "/resolve", Map.of("reason", "Ordered by phone")), 200);
        assertThat(JsonPath.<String>read(done, "$.status")).isEqualTo("RESOLVED");
        assertThat(JsonPath.<String>read(done, "$.resolution")).isEqualTo("Ordered by phone");
        post(it.owner(), "/api/v1/alerts/" + alertId + "/resolve", Map.of()).expectStatus().isEqualTo(409);
        post(register("Ev Four B"), "/api/v1/alerts/" + alertId + "/resolve", Map.of()).expectStatus().isNotFound();
    }

    private long orgOf(Item it) {
        return ((Number) it.owner().read("$.user.organization.id")).longValue();
    }

    private int outboxRows(Item it) {
        return jdbc.queryForObject("select count(*) from outbox_events where org_id = ?", Integer.class, orgOf(it));
    }
}
