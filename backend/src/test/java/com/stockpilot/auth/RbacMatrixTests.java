package com.stockpilot.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.stockpilot.support.IntegrationTest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Who may call what, for every /api/v1 endpoint. The table below is the spec:
 * <ul>
 *   <li>it must list exactly the endpoints the app serves (a new endpoint fails here until it is classified);</li>
 *   <li>without a token every non-public endpoint answers 401;</li>
 *   <li>each role gets 403 {@code FORBIDDEN} exactly where the table says, and never elsewhere.</li>
 * </ul>
 * Request bodies are validated before {@code @PreAuthorize} runs, so denied calls carry a body that passes
 * validation ({@link #BODIES}); otherwise the 400 would hide whether the role check exists. Ids that aren't the
 * store's are made up: allowed roles then get 404/400/409, which is fine, as long as it isn't the role denial.
 * Store-level rules (assigned stores, managers of a transfer's stores) are covered in the feature tests.
 */
class RbacMatrixTests extends IntegrationTest {

    enum Access { PUBLIC, ANY, MANAGER, OWNER }

    private static final Map<String, Access> MATRIX = new LinkedHashMap<>();

    private static void row(Access access, String... endpoints) {
        for (String e : endpoints) MATRIX.put(e, access);
    }

    static {
        row(Access.PUBLIC,
                "POST /api/v1/auth/register", "POST /api/v1/auth/login", "POST /api/v1/auth/refresh",
                "POST /api/v1/auth/logout", "POST /api/v1/auth/forgot-password", "POST /api/v1/auth/reset-password",
                "POST /api/v1/auth/invites/preview", "POST /api/v1/auth/invites/accept", "GET /api/v1/meta");
        row(Access.ANY,
                "GET /api/v1/auth/me", "GET /api/v1/org",
                "GET /api/v1/stores", "GET /api/v1/stores/{id}",
                "GET /api/v1/products", "GET /api/v1/products/{id}", "GET /api/v1/variants/lookup", "GET /api/v1/categories",
                "GET /api/v1/stores/{storeId}/stock", "GET /api/v1/stores/{storeId}/stock/summary",
                "GET /api/v1/stores/{storeId}/stock/{variantId}", "GET /api/v1/variants/{variantId}/stock",
                "GET /api/v1/stores/{storeId}/movements",
                "POST /api/v1/stores/{storeId}/checkout", "POST /api/v1/stores/{storeId}/orders",
                "GET /api/v1/stores/{storeId}/orders", "GET /api/v1/stores/{storeId}/sales/summary",
                "GET /api/v1/orders/{orderId}", "POST /api/v1/orders/{orderId}/reserve", "POST /api/v1/orders/{orderId}/pay",
                "POST /api/v1/orders/{orderId}/cancel", "POST /api/v1/orders/{orderId}/returns",
                "GET /api/v1/orders/{orderId}/invoice.pdf");
        row(Access.MANAGER,
                "GET /api/v1/stores/directory",
                "POST /api/v1/products", "PATCH /api/v1/products/{id}", "GET /api/v1/products/{id}/history",
                "POST /api/v1/products/{id}/variants", "PATCH /api/v1/variants/{id}",
                "POST /api/v1/categories", "PATCH /api/v1/categories/{id}",
                "GET /api/v1/suppliers", "POST /api/v1/suppliers", "PATCH /api/v1/suppliers/{id}",
                "POST /api/v1/stores/{storeId}/adjustments",
                "GET /api/v1/stores/{storeId}/purchase-orders", "POST /api/v1/stores/{storeId}/purchase-orders",
                "GET /api/v1/purchase-orders/{id}", "PUT /api/v1/purchase-orders/{id}",
                "POST /api/v1/purchase-orders/{id}/send", "POST /api/v1/purchase-orders/{id}/receipts",
                "POST /api/v1/purchase-orders/{id}/cancel", "GET /api/v1/purchase-orders/{id}/pdf",
                "GET /api/v1/stores/{storeId}/transfers", "POST /api/v1/transfers", "GET /api/v1/transfers/{id}",
                "POST /api/v1/transfers/{id}/approve", "POST /api/v1/transfers/{id}/reject",
                "POST /api/v1/transfers/{id}/cancel", "POST /api/v1/transfers/{id}/dispatch",
                "POST /api/v1/transfers/{id}/receive",
                "GET /api/v1/stores/{storeId}/alerts", "GET /api/v1/stores/{storeId}/alerts/summary",
                "POST /api/v1/alerts/{id}/resolve",
                "GET /api/v1/stores/{storeId}/reports/dashboard", "GET /api/v1/stores/{storeId}/reports/sales-trend",
                "GET /api/v1/stores/{storeId}/reports/top-products", "GET /api/v1/stores/{storeId}/reports/slow-movers",
                "GET /api/v1/stores/{storeId}/reports/stock-valuation",
                "POST /api/v1/imports/products", "GET /api/v1/imports/products",
                "GET /api/v1/imports/products/{executionId}", "GET /api/v1/imports/products/{executionId}/errors",
                "GET /api/v1/imports/products/{executionId}/errors.csv",
                "POST /api/v1/imports/products/{executionId}/restart");
        row(Access.OWNER,
                "PATCH /api/v1/org", "POST /api/v1/stores", "PATCH /api/v1/stores/{id}",
                "GET /api/v1/users", "PATCH /api/v1/users/{id}",
                "GET /api/v1/invites", "POST /api/v1/invites", "DELETE /api/v1/invites/{id}",
                "GET /api/v1/reports/stores",
                "POST /api/v1/jobs/{name}/run", "GET /api/v1/jobs/{name}/runs", "GET /api/v1/jobs/executions/{id}");
    }

    private static final long MISSING = 999_999_999L;
    private static final Map<String, Object> PO_LINE = Map.of("variantId", MISSING, "qty", 1);

    /** Bodies that pass bean validation, for endpoints whose body is required. */
    private static final Map<String, Object> BODIES = Map.ofEntries(
            Map.entry("PATCH /api/v1/org", Map.of("name", "Matrix Org")),
            Map.entry("POST /api/v1/stores", Map.of("code", "MX1", "name", "Matrix", "type", "OUTLET")),
            Map.entry("PATCH /api/v1/stores/{id}", Map.of("name", "Matrix Main")),
            Map.entry("PATCH /api/v1/users/{id}", Map.of("name", "Someone")),
            Map.entry("POST /api/v1/invites", Map.of("email", "matrix@test.local", "role", "CASHIER", "storeIds", List.of(MISSING))),
            Map.entry("POST /api/v1/products", Map.of("name", "Matrix", "gstRate", 12, "tracksExpiry", false,
                    "variants", List.of(Map.of("sku", "MX-1", "name", "MX", "mrp", 1, "sellPrice", 1, "costPrice", 1)))),
            Map.entry("PATCH /api/v1/products/{id}", Map.of("version", 0)),
            Map.entry("POST /api/v1/products/{id}/variants", Map.of("sku", "MX-2", "name", "MX", "mrp", 1, "sellPrice", 1, "costPrice", 1)),
            Map.entry("PATCH /api/v1/variants/{id}", Map.of("version", 0)),
            Map.entry("POST /api/v1/categories", Map.of("name", "Matrix")),
            Map.entry("PATCH /api/v1/categories/{id}", Map.of("name", "Matrix")),
            Map.entry("POST /api/v1/suppliers", Map.of("name", "Matrix")),
            Map.entry("PATCH /api/v1/suppliers/{id}", Map.of("name", "Matrix")),
            Map.entry("POST /api/v1/stores/{storeId}/adjustments", Map.of("reason", "DAMAGE",
                    "lines", List.of(Map.of("variantId", MISSING, "qtyDelta", -1)))),
            Map.entry("POST /api/v1/stores/{storeId}/purchase-orders", Map.of("supplierId", MISSING, "lines", List.of(PO_LINE))),
            Map.entry("PUT /api/v1/purchase-orders/{id}", Map.of("version", 0, "supplierId", MISSING, "lines", List.of(PO_LINE))),
            Map.entry("POST /api/v1/purchase-orders/{id}/receipts", Map.of("lines", List.of(Map.of("lineId", MISSING, "qty", 1)))),
            Map.entry("POST /api/v1/transfers", Map.of("fromStoreId", MISSING, "toStoreId", MISSING, "lines", List.of(PO_LINE))));

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Test
    void matrixListsEveryEndpoint() {
        Set<String> served = new TreeSet<>();
        mappings.getHandlerMethods().keySet().forEach(info -> {
            if (info.getPathPatternsCondition() == null) return;
            for (String path : info.getPathPatternsCondition().getPatternValues()) {
                if (!path.startsWith("/api/v1/")) continue;
                info.getMethodsCondition().getMethods().forEach(m -> served.add(m.name() + " " + path));
            }
        });
        assertThat(served).as("endpoints served vs. listed in the RBAC matrix").isEqualTo(new TreeSet<>(MATRIX.keySet()));
    }

    @Test
    void anonymousCallsAreRejected() {
        List<String> wrong = new ArrayList<>();
        MATRIX.forEach((endpoint, access) -> {
            if (access == Access.PUBLIC) return;
            Call call = Call.of(endpoint, 1L);
            int status = http.method(call.method()).uri(call.uri()).exchange().returnResult().getStatus().value();
            if (status != 401) wrong.add(endpoint + " → " + status);
        });
        assertThat(wrong).as("non-public endpoints that didn't answer 401 without a token").isEmpty();
    }

    @Test
    void eachRoleIsDeniedExactlyWhereTheMatrixSays() {
        Session owner = register("Matrix Org");
        long store = owner.firstStoreId();
        Map<String, Session> sessions = Map.of(
                "OWNER", owner,
                "MANAGER", inviteAndAccept(owner, "MANAGER", store),
                "CASHIER", inviteAndAccept(owner, "CASHIER", store));

        List<String> wrong = new ArrayList<>();
        MATRIX.forEach((endpoint, access) -> {
            if (access == Access.PUBLIC) return;
            Call call = Call.of(endpoint, store);
            sessions.forEach((role, session) -> {
                boolean allowed = switch (access) {
                    case PUBLIC, ANY -> true;
                    case MANAGER -> !role.equals("CASHIER");
                    case OWNER -> role.equals("OWNER");
                };
                var result = send(session, endpoint, call);
                boolean denied = result.status() == 403 && "FORBIDDEN".equals(result.code());
                if (allowed == denied) {
                    wrong.add("%s as %s → %d %s (expected %s)".formatted(endpoint, role, result.status(),
                            result.code(), allowed ? "allowed" : "403 FORBIDDEN"));
                }
            });
        });
        assertThat(wrong).as("role checks that don't match the matrix").isEmpty();
    }

    private record Result(int status, String code) {}

    private Result send(Session s, String endpoint, Call call) {
        var request = http.method(call.method()).uri(call.uri())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.accessToken());
        if (endpoint.equals("POST /api/v1/imports/products")) {
            var parts = new LinkedMultiValueMap<String, Object>();
            parts.add("file", new ByteArrayResource("sku,name\n".getBytes()) {
                @Override
                public String getFilename() {
                    return "products.csv";
                }
            });
            request.contentType(MediaType.MULTIPART_FORM_DATA).body(parts);
        } else if (BODIES.containsKey(endpoint)) {
            request.contentType(MediaType.APPLICATION_JSON).body(BODIES.get(endpoint));
        }
        var result = request.exchange().returnResult(String.class);
        String body = result.getResponseBody();
        String code = null;
        if (result.getStatus().isError() && body != null && body.startsWith("{")) {
            code = JsonPath.parse(body).read("$.code"); // problem details always carry a code
        }
        return new Result(result.getStatus().value(), code);
    }

    /** An endpoint turned into a concrete request: store placeholders get the store, other ids a missing one. */
    private record Call(HttpMethod method, String uri) {
        static Call of(String endpoint, long storeId) {
            String[] parts = endpoint.split(" ", 2);
            String path = parts[1];
            if (path.startsWith("/api/v1/stores/{id}")) path = path.replace("{id}", String.valueOf(storeId));
            path = path.replace("{storeId}", String.valueOf(storeId))
                    .replace("{name}", "reorder")
                    .replaceAll("\\{[A-Za-z]+}", String.valueOf(MISSING));
            if (path.endsWith("/variants/lookup")) path += "?code=nothing";
            return new Call(HttpMethod.valueOf(parts[0]), path);
        }
    }
}
