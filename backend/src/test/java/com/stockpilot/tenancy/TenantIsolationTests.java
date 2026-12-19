package com.stockpilot.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.common.tenancy.TenantTx;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreRepository;
import com.stockpilot.support.IntegrationTest;
import com.stockpilot.user.UserRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Org A must never see or touch org B's data, whatever ids it guesses. */
class TenantIsolationTests extends IntegrationTest {

    @Autowired TenantTx tx;
    @Autowired StoreRepository stores;
    @Autowired UserRepository users;

    @Test
    void otherOrgsStoresAreInvisibleOverHttp() {
        Session a = register("Tenant A");
        Session b = register("Tenant B");
        long bStore = b.firstStoreId();

        get(a, "/api/v1/stores/" + bStore).expectStatus().isNotFound();
        patch(a, "/api/v1/stores/" + bStore, Map.of("name", "Mine now")).expectStatus().isNotFound();
        get(a, "/api/v1/stores").expectStatus().isOk().expectBody()
                .jsonPath("$[?(@.id == " + bStore + ")]").doesNotExist();
    }

    @Test
    void otherOrgsUsersAreInvisibleOverHttp() {
        Session a = register("Tenant C");
        Session b = register("Tenant D");
        long bOwner = ((Number) b.read("$.user.id")).longValue();

        get(a, "/api/v1/users").expectStatus().isOk().expectBody().jsonPath("$.length()").isEqualTo(1);
        patch(a, "/api/v1/users/" + bOwner, Map.of("active", false)).expectStatus().isNotFound();
    }

    @Test
    void cannotInviteIntoAnotherOrgsStore() {
        Session a = register("Tenant E");
        Session b = register("Tenant F");
        post(a, "/api/v1/invites", Map.of("email", uniqueEmail("sneaky"), "role", "CASHIER",
                "storeIds", List.of(b.firstStoreId())))
                .expectStatus().isBadRequest().expectBody().jsonPath("$.code").isEqualTo("STORE_NOT_FOUND");
    }

    @Test
    void hibernateFiltersEveryRepositoryQueryByTenant() {
        Session a = register("Tenant G");
        Session b = register("Tenant H");
        long orgA = ((Number) a.read("$.user.organization.id")).longValue();
        long orgB = ((Number) b.read("$.user.organization.id")).longValue();

        List<Store> seenByA = tx.as(orgA, stores::findAll);
        assertThat(seenByA).isNotEmpty().allSatisfy(s -> assertThat(s.getOrgId()).isEqualTo(orgA));
        java.util.Optional<Store> found = tx.as(orgA, () -> stores.findById(b.firstStoreId()));
        assertThat(found).isEmpty();
        java.util.Optional<com.stockpilot.user.AppUser> user = tx.as(orgB, () -> users.findByEmail(a.email()));
        assertThat(user).isEmpty();
    }

    @Test
    void noTenantMeansNoRows() {
        register("Tenant I");
        List<Store> none = tx.as(TenantContext.NONE, stores::findAll);
        assertThat(none).isEmpty();
    }
}
