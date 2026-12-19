package com.stockpilot;

import org.springframework.boot.SpringApplication;

public class TestStockpilotApplication {

	public static void main(String[] args) {
		SpringApplication.from(StockpilotApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
