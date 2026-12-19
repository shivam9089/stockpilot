package com.stockpilot;

import static org.assertj.core.api.Assertions.assertThat;

import com.stockpilot.support.IntegrationTest;
import org.junit.jupiter.api.Test;

/** Boots the whole app against real Postgres/Redis: Flyway runs, Hibernate validates the schema. */
class StockpilotApplicationTests extends IntegrationTest {

    private String publicGet(String path) {
        return http.get().uri(path).exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
    }

    @Test
    void healthIsUp() {
        assertThat(publicGet("/actuator/health")).contains("\"UP\"");
    }

    @Test
    void metaEndpointIsPublic() {
        assertThat(publicGet("/api/v1/meta")).contains("StockPilot");
    }

    @Test
    void openApiDocsArePublic() {
        assertThat(publicGet("/api/openapi.json")).contains("/api/v1/meta").contains("/api/v1/auth/login");
    }
}
