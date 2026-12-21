package com.stockpilot.common.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("app")
public record AppProperties(
        @NotBlank String webUrl,
        @NotNull Jwt jwt,
        @NotNull Cookie cookie,
        @NotNull RateLimit rateLimit,
        @NotNull Mail mail) {

    /** HS256 needs a secret of at least 256 bits. */
    public record Jwt(
            @NotBlank @Size(min = 32) String secret,
            @NotBlank String issuer,
            @NotNull Duration accessTtl,
            @NotNull Duration refreshTtl,
            @NotNull Duration refreshGrace) {}

    public record Cookie(boolean secure) {}

    public record RateLimit(int loginPerIpPerMinute, int loginPerAccountPerMinute, int forgotPerIpPerMinute) {}

    public record Mail(@NotBlank String from) {}
}
