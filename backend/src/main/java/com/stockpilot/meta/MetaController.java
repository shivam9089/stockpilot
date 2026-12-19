package com.stockpilot.meta;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/meta")
public class MetaController {

    private final String version;

    public MetaController(@Value("${app.version}") String version) {
        this.version = version;
    }

    public record Meta(String name, String version, Instant serverTime) {}

    @GetMapping
    public Meta meta() {
        return new Meta("StockPilot", version, Instant.now());
    }
}
