package com.stockpilot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Boots the whole app against a real Postgres (Testcontainers): Flyway runs, Hibernate validates. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class StockpilotApplicationTests {

    @Autowired RestTestClient http;

    private String getBody(String path) {
        return http.get().uri(path).exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
    }

    @Test
    void healthIsUp() {
        assertThat(getBody("/actuator/health")).contains("\"UP\"");
    }

    @Test
    void metaEndpointAnswers() {
        assertThat(getBody("/api/v1/meta")).contains("StockPilot");
    }

    @Test
    void openApiDocsAreServed() {
        assertThat(getBody("/api/openapi.json")).contains("/api/v1/meta");
    }
}
