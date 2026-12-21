package com.stockpilot.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.support.IntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CatalogTests extends IntegrationTest {

    @Autowired EntityManagerFactory emf;

    @Test
    void ownerCreatesProductWithVariantsAndEveryoneCanRead() {
        Session owner = register("Cat One");
        String a = sku("PCM"), b = sku("PCM");
        String created = createProduct(owner, "Paracetamol 500mg", true, a, b);
        long productId = id(created, "$.id");
        assertThat(JsonPath.<List<String>>read(created, "$.variants[*].sku")).containsExactly(a, b);
        assertThat(JsonPath.<Integer>read(created, "$.version")).isZero();

        Session cashier = inviteAndAccept(owner, "CASHIER", owner.firstStoreId());
        get(cashier, "/api/v1/products/" + productId).expectStatus().isOk();
        post(cashier, "/api/v1/products", Map.of("name", "X", "gstRate", 5, "variants",
                List.of(Map.of("sku", sku("X"), "name", "X", "mrp", 1, "sellPrice", 1, "costPrice", 1))))
                .expectStatus().isForbidden();
    }

    @Test
    void skuAndBarcodeAreUniquePerOrgCaseInsensitive() {
        Session owner = register("Cat Two");
        String s = sku("ORS");
        createProduct(owner, "ORS Sachet", false, s);
        Map<String, Object> dup = Map.of("name", "Copy", "gstRate", 5, "variants",
                List.of(Map.of("sku", s.toLowerCase(), "name", "v", "mrp", 10, "sellPrice", 10, "costPrice", 5)));
        post(owner, "/api/v1/products", dup).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("DUPLICATE_SKU");

        String barcode = "890" + System.nanoTime() % 1_000_000_000L;
        Map<String, Object> withBarcode = Map.of("name", "B1", "gstRate", 5, "variants",
                List.of(Map.of("sku", sku("B"), "barcode", barcode, "name", "v", "mrp", 10, "sellPrice", 10, "costPrice", 5)));
        post(owner, "/api/v1/products", withBarcode).expectStatus().isCreated();
        Map<String, Object> sameBarcode = Map.of("name", "B2", "gstRate", 5, "variants",
                List.of(Map.of("sku", sku("B"), "barcode", barcode, "name", "v", "mrp", 10, "sellPrice", 10, "costPrice", 5)));
        post(owner, "/api/v1/products", sameBarcode).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("DUPLICATE_BARCODE");

        createProduct(register("Cat Two B"), "ORS Sachet", false, s); // another org may reuse the SKU
    }

    @Test
    void sellingAboveMrpIsRejected() {
        Session owner = register("Cat Three");
        post(owner, "/api/v1/products", Map.of("name", "Too pricey", "gstRate", 5, "variants",
                List.of(Map.of("sku", sku("P"), "name", "v", "mrp", 50, "sellPrice", 51, "costPrice", 40))))
                .expectStatus().isBadRequest().expectBody().jsonPath("$.code").isEqualTo("PRICE_ABOVE_MRP");
    }

    @Test
    void staleVersionIsAConflict() {
        Session owner = register("Cat Four");
        long id = id(createProduct(owner, "Cough Syrup", true, sku("CS")), "$.id");
        String updated = body(patch(owner, "/api/v1/products/" + id, Map.of("version", 0, "name", "Cough Syrup 100ml")), 200);
        assertThat(JsonPath.<Integer>read(updated, "$.version")).isEqualTo(1);

        // A second editor still holding version 0 must not overwrite the first edit.
        patch(owner, "/api/v1/products/" + id, Map.of("version", 0, "brand", "Stale"))
                .expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("CONCURRENT_UPDATE");

        long variantId = id(updated, "$.variants[0].id");
        patch(owner, "/api/v1/variants/" + variantId, Map.of("version", 0, "sellPrice", 80)).expectStatus().isOk()
                .expectBody().jsonPath("$.sellPrice").isEqualTo(80.0).jsonPath("$.version").isEqualTo(1);
        patch(owner, "/api/v1/variants/" + variantId, Map.of("version", 0, "sellPrice", 70))
                .expectStatus().isEqualTo(409);
    }

    @Test
    void searchMatchesNameBrandSkuAndBarcode() {
        Session owner = register("Cat Five");
        String exactSku = sku("VITC");
        String barcode = "8901" + System.nanoTime() % 100_000_000L;
        long cat = id(body(post(owner, "/api/v1/categories", Map.of("name", "Vitamins")), 201), "$.id");
        post(owner, "/api/v1/products", Map.of("name", "Vitamin C 500", "brand", "Limcee", "categoryId", cat,
                "gstRate", 12, "variants", List.of(Map.of("sku", exactSku, "barcode", barcode, "name", "Strip of 15",
                        "mrp", 30, "sellPrice", 28, "costPrice", 20)))).expectStatus().isCreated();
        createProduct(owner, "Antacid Gel", false, sku("ANT"));

        get(owner, "/api/v1/products?q=vitamin").expectBody().jsonPath("$.totalElements").isEqualTo(1);
        get(owner, "/api/v1/products?q=limcee").expectBody().jsonPath("$.items[0].name").isEqualTo("Vitamin C 500");
        get(owner, "/api/v1/products?q=" + exactSku.toLowerCase()).expectBody().jsonPath("$.totalElements").isEqualTo(1);
        get(owner, "/api/v1/products?q=" + barcode).expectBody().jsonPath("$.totalElements").isEqualTo(1);
        get(owner, "/api/v1/products?categoryId=" + cat).expectBody().jsonPath("$.totalElements").isEqualTo(1);
        get(owner, "/api/v1/products?q=100%25").expectBody().jsonPath("$.totalElements").isEqualTo(0); // % is literal
        get(owner, "/api/v1/products?sort=password").expectStatus().isBadRequest();
    }

    @Test
    void productListRunsAFixedNumberOfQueries() {
        Session owner = register("Cat Six");
        for (int i = 0; i < 30; i++) createProduct(owner, "Item " + i, false, sku("Q" + i), sku("R" + i));
        var stats = emf.unwrap(SessionFactory.class).getStatistics();

        stats.clear();
        get(owner, "/api/v1/products?size=10").expectStatus().isOk().expectBody().jsonPath("$.items.length()").isEqualTo(10);
        long small = stats.getPrepareStatementCount();
        stats.clear();
        get(owner, "/api/v1/products?size=25").expectStatus().isOk().expectBody().jsonPath("$.items.length()").isEqualTo(25);
        long large = stats.getPrepareStatementCount();

        // page + count + variants-for-the-page, whatever the page size (an N+1 would be 25+)
        assertThat(small).isEqualTo(3);
        assertThat(large).isEqualTo(3);
    }

    @Test
    void historyShowsWhoChangedWhat() {
        Session owner = register("Cat Seven");
        String created = createProduct(owner, "Antiseptic Liquid", false, sku("AL"));
        long id = id(created, "$.id");
        long variantId = id(created, "$.variants[0].id");
        patch(owner, "/api/v1/products/" + id, Map.of("version", 0, "name", "Antiseptic Liquid 500ml")).expectStatus().isOk();
        patch(owner, "/api/v1/variants/" + variantId, Map.of("version", 0, "sellPrice", 85)).expectStatus().isOk();

        String history = body(get(owner, "/api/v1/products/" + id + "/history"), 200);
        assertThat(JsonPath.<List<String>>read(history, "$[*].action")).containsExactly("UPDATED", "UPDATED", "CREATED", "CREATED");
        assertThat(JsonPath.<List<Object>>read(history, "$[0].changes.sellPrice")).hasSize(2);
        assertThat(JsonPath.<List<Object>>read(history, "$[1].changes.name"))
                .containsExactly("Antiseptic Liquid", "Antiseptic Liquid 500ml");
        assertThat(JsonPath.<String>read(history, "$[0].userName")).isEqualTo("Owner Cat Seven");

        Session other = register("Cat Seven B");
        get(other, "/api/v1/products/" + id + "/history").expectStatus().isNotFound();
    }

    @Test
    void lookupFindsBySkuOrBarcodeWithAvailability() {
        Session owner = register("Cat Eight");
        String s = sku("LK");
        String created = createProduct(owner, "Bandage Roll", false, s);
        long variantId = id(created, "$.variants[0].id");
        long store = owner.firstStoreId();
        post(owner, "/api/v1/stores/" + store + "/adjustments", Map.of("reason", "OPENING_STOCK",
                "lines", List.of(Map.of("variantId", variantId, "qtyDelta", 7)))).expectStatus().isCreated();

        get(owner, "/api/v1/variants/lookup?code=" + s.toLowerCase() + "&storeId=" + store).expectStatus().isOk()
                .expectBody().jsonPath("$[0].variantId").isEqualTo(variantId).jsonPath("$[0].available").isEqualTo(7);
        get(owner, "/api/v1/variants/lookup?code=nothing-here").expectBody().jsonPath("$.length()").isEqualTo(0);
    }

    @Test
    void otherOrgsProductsAreInvisible() {
        Session a = register("Cat Nine A");
        Session b = register("Cat Nine B");
        long id = id(createProduct(b, "Secret Product", false, sku("SEC")), "$.id");
        get(a, "/api/v1/products/" + id).expectStatus().isNotFound();
        get(a, "/api/v1/products?q=secret").expectBody().jsonPath("$.totalElements").isEqualTo(0);
        patch(a, "/api/v1/products/" + id, Map.of("version", 0, "name", "Mine")).expectStatus().isNotFound();
    }

    @Test
    void categoriesAndSuppliers() {
        Session owner = register("Cat Ten");
        long parent = id(body(post(owner, "/api/v1/categories", Map.of("name", "Medicines")), 201), "$.id");
        long child = id(body(post(owner, "/api/v1/categories", Map.of("name", "Pain Relief", "parentId", parent)), 201), "$.id");
        post(owner, "/api/v1/categories", Map.of("name", "Too Deep", "parentId", child)).expectStatus().isBadRequest();
        post(owner, "/api/v1/categories", Map.of("name", "medicines")).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("DUPLICATE_CATEGORY");

        long supplier = id(body(post(owner, "/api/v1/suppliers", Map.of("name", "Apollo Distributors",
                "email", "Orders@Apollo.test", "leadTimeDays", 3)), 201), "$.id");
        get(owner, "/api/v1/suppliers").expectBody().jsonPath("$[0].email").isEqualTo("orders@apollo.test");
        patch(owner, "/api/v1/suppliers/" + supplier, Map.of("active", false)).expectStatus().isOk()
                .expectBody().jsonPath("$.active").isEqualTo(false);
    }
}
