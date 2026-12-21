package com.stockpilot.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DatabaseUrlEnvironmentPostProcessorTests {

    @Test
    void convertsAProviderUrl() {
        var p = DatabaseUrlEnvironmentPostProcessor.toDataSource(
                "postgresql://neondb_owner:s3cr%40t@ep-x-1.ap-southeast-1.aws.neon.tech/stockpilot?sslmode=require&channel_binding=require");
        assertThat(p).containsEntry("spring.datasource.url",
                        "jdbc:postgresql://ep-x-1.ap-southeast-1.aws.neon.tech/stockpilot?sslmode=require")
                .containsEntry("spring.datasource.username", "neondb_owner")
                .containsEntry("spring.datasource.password", "s3cr@t");
    }

    @Test
    void keepsThePort() {
        var p = DatabaseUrlEnvironmentPostProcessor.toDataSource("postgres://u:p@localhost:5433/db");
        assertThat(p).containsEntry("spring.datasource.url", "jdbc:postgresql://localhost:5433/db");
    }

    @Test
    void rejectsOtherSchemes() {
        assertThatThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toDataSource("mysql://u:p@h/db"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
