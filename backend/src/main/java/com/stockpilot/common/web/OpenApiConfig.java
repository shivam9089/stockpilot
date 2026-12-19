package com.stockpilot.common.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.ArrayList;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI stockPilotOpenApi(@Value("${app.version}") String version) {
        return new OpenAPI()
                .info(new Info().title("StockPilot API").version(version)
                        .description("Inventory, POS and purchasing for multi-store retail"))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }

    /**
     * Response DTOs are records whose fields are always present, so mark them all required:
     * the generated TypeScript types then aren't all optional. Request DTOs keep what bean
     * validation says (@NotNull / @NotBlank → required).
     */
    @Bean
    OpenApiCustomizer requiredResponseFields() {
        return api -> {
            if (api.getComponents() == null || api.getComponents().getSchemas() == null) return;
            api.getComponents().getSchemas().forEach((name, schema) -> {
                if (name.endsWith("Request") || schema.getProperties() == null) return;
                schema.setRequired(new ArrayList<>(schema.getProperties().keySet()));
            });
        };
    }
}
