package com.stockpilot.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DatabaseUrlEnvironmentPostProcessorTests {

    @Test
    void convertsAProviderUrl() {
        var p = DatabaseUrlEnvironmentPostProcessor.toDataSource(
                "postgresql://app:not%40secret@db.example.invalid/stockpilot?sslmode=require&channel_binding=require");
        assertThat(p).containsEntry("spring.datasource.url",
                        "jdbc:postgresql://db.example.invalid/stockpilot?sslmode=require")
                .containsEntry("spring.datasource.username", "app")
                .containsEntry("spring.datasource.password", "not@secret");
    }

    @Test
    void keepsThePort() {
        var p = DatabaseUrlEnvironmentPostProcessor.toDataSource("postgres://localhost:5433/db");
        assertThat(p).containsEntry("spring.datasource.url", "jdbc:postgresql://localhost:5433/db");
    }

    @Test
    void rejectsOtherSchemes() {
        assertThatThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toDataSource("mysql://u:p@h/db"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
