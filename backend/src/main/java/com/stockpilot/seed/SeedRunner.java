package com.stockpilot.seed;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * ./mvnw spring-boot:run -Dspring-boot.run.profiles=seed [-Dspring-boot.run.arguments=--app.seed.reset=true]
 * Seeds, then exits.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
public class SeedRunner implements ApplicationRunner {

    private final DemoSeeder seeder;
    private final ConfigurableApplicationContext context;
    private final int products;
    private final boolean reset;
    private final String password;

    public SeedRunner(DemoSeeder seeder, ConfigurableApplicationContext context,
            @Value("${app.seed.products:900}") int products,
            @Value("${app.seed.reset:false}") boolean reset,
            @Value("${app.seed.password}") String password) {
        this.seeder = seeder;
        this.context = context;
        this.products = products;
        this.reset = reset;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        seeder.seed(products, reset, password);
        System.exit(SpringApplication.exit(context, () -> 0));
    }
}
