package com.stockpilot.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.stockpilot.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class InviteAndRbacTests extends IntegrationTest {

    @Test
    void invitedCashierSeesOnlyAssignedStore() {
        Session owner = register("Chain One");
        long main = owner.firstStoreId();
        long branch = createStore(owner, "BR1");

        // Preview shows who invited you before you set a password.
        String email = uniqueEmail("cashier");
        post(owner, "/api/v1/invites", Map.of("email", email, "role", "CASHIER", "storeIds", List.of(branch)))
                .expectStatus().isCreated();
        http.post().uri("/api/v1/auth/invites/preview").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("token", mail.lastTokenFor(email))).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.organizationName").isEqualTo("Chain One").jsonPath("$.role").isEqualTo("CASHIER");

        Session cashier = inviteAndAccept(owner, "CASHIER", branch);
        assertThat(cashier.<String>read("$.user.role")).isEqualTo("CASHIER");
        assertThat(cashier.<List<Integer>>read("$.user.stores[*].id")).containsExactly((int) branch);

        get(cashier, "/api/v1/stores").expectStatus().isOk().expectBody()
                .jsonPath("$.length()").isEqualTo(1).jsonPath("$[0].id").isEqualTo(branch);
        get(cashier, "/api/v1/stores/" + branch).expectStatus().isOk();
        get(cashier, "/api/v1/stores/" + main).expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("STORE_ACCESS_DENIED");
    }

    @Test
    void cashierCannotDoOwnerThings() {
        Session owner = register("Chain Two");
        Session cashier = inviteAndAccept(owner, "CASHIER", owner.firstStoreId());

        post(cashier, "/api/v1/stores", Map.of("code", "X1", "name", "X", "type", "OUTLET"))
                .expectStatus().isForbidden().expectBody().jsonPath("$.code").isEqualTo("FORBIDDEN");
        post(cashier, "/api/v1/invites", Map.of("email", uniqueEmail("x"), "role", "CASHIER",
                "storeIds", List.of(owner.firstStoreId()))).expectStatus().isForbidden();
        get(cashier, "/api/v1/users").expectStatus().isForbidden();
        patch(cashier, "/api/v1/org", Map.of("name", "Hacked")).expectStatus().isForbidden();
        get(cashier, "/api/v1/org").expectStatus().isOk();
    }

    @Test
    void inviteLinkWorksOnlyOnce() {
        Session owner = register("Chain Three");
        String email = uniqueEmail("once");
        post(owner, "/api/v1/invites", Map.of("email", email, "role", "MANAGER", "storeIds", List.of(owner.firstStoreId())))
                .expectStatus().isCreated();
        String token = mail.lastTokenFor(email);
        Map<String, String> accept = Map.of("token", token, "name", "M", "password", PASSWORD);
        http.post().uri("/api/v1/auth/invites/accept").contentType(MediaType.APPLICATION_JSON).body(accept)
                .exchange().expectStatus().isCreated();
        http.post().uri("/api/v1/auth/invites/accept").contentType(MediaType.APPLICATION_JSON).body(accept)
                .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.code").isEqualTo("INVITE_INVALID");
    }

    @Test
    void reInvitingReplacesThePendingInvite() {
        Session owner = register("Chain Four");
        String email = uniqueEmail("again");
        Map<String, Object> body = Map.of("email", email, "role", "CASHIER", "storeIds", List.of(owner.firstStoreId()));
        post(owner, "/api/v1/invites", body).expectStatus().isCreated();
        String first = mail.lastTokenFor(email);
        post(owner, "/api/v1/invites", body).expectStatus().isCreated();

        get(owner, "/api/v1/invites").expectStatus().isOk().expectBody().jsonPath("$.length()").isEqualTo(1);
        http.post().uri("/api/v1/auth/invites/preview").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("token", first)).exchange().expectStatus().isBadRequest();
    }

    @Test
    void cannotInviteAnEmailThatExistsInAnotherOrg() {
        Session other = register("Other Org");
        Session owner = register("Chain Five");
        post(owner, "/api/v1/invites", Map.of("email", other.email(), "role", "CASHIER",
                "storeIds", List.of(owner.firstStoreId())))
                .expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("EMAIL_TAKEN");
    }

    @Test
    void roleChangeTakesEffectAndRevokesSessions() {
        Session owner = register("Chain Six");
        Session cashier = inviteAndAccept(owner, "CASHIER", owner.firstStoreId());
        long cashierId = ((Number) cashier.read("$.user.id")).longValue();

        patch(owner, "/api/v1/users/" + cashierId, Map.of("role", "MANAGER")).expectStatus().isOk()
                .expectBody().jsonPath("$.role").isEqualTo("MANAGER");
        refresh(cashier.refreshCookie()).expectStatus().isUnauthorized();
        assertThat(login(cashier.email(), PASSWORD).<String>read("$.user.role")).isEqualTo("MANAGER");
    }

    @Test
    void deactivatedUserCannotSignIn() {
        Session owner = register("Chain Seven");
        Session cashier = inviteAndAccept(owner, "CASHIER", owner.firstStoreId());
        long cashierId = ((Number) cashier.read("$.user.id")).longValue();

        patch(owner, "/api/v1/users/" + cashierId, Map.of("active", false)).expectStatus().isOk();
        refresh(cashier.refreshCookie()).expectStatus().isUnauthorized();
        http.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", cashier.email(), "password", PASSWORD)).exchange()
                .expectStatus().isForbidden().expectBody().jsonPath("$.code").isEqualTo("ACCOUNT_DISABLED");
    }

    @Test
    void ownerCannotDemoteThemselves() {
        Session owner = register("Chain Eight");
        long ownerId = ((Number) owner.read("$.user.id")).longValue();
        patch(owner, "/api/v1/users/" + ownerId, Map.of("role", "CASHIER"))
                .expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("CANNOT_CHANGE_SELF");
    }

    @Test
    void storeCodesAreUniquePerOrg() {
        Session a = register("Codes A");
        Session b = register("Codes B");
        createStore(a, "dup-1");
        post(a, "/api/v1/stores", Map.of("code", "DUP-1", "name", "Again", "type", "OUTLET"))
                .expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("STORE_CODE_TAKEN");
        createStore(b, "DUP-1"); // a different org may reuse it
    }
}
