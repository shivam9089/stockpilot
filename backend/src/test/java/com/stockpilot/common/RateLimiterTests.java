package com.stockpilot.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.ratelimit.RateLimiter;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

class RateLimiterTests {

    @Test
    void memoryLimiterBlocksAfterLimitWithRetryAfter() {
        RateLimiter limiter = new RateLimiter(null);
        for (int i = 0; i < 3; i++) limiter.check("k", 3, Duration.ofMinutes(1));
        assertThatThrownBy(() -> limiter.check("k", 3, Duration.ofMinutes(1)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("RATE_LIMITED");
                    assertThat(Integer.parseInt(e.getHeaders().get("Retry-After"))).isBetween(1, 60);
                });
        limiter.check("other-key", 3, Duration.ofMinutes(1)); // separate keys, separate counters
    }

    @Test
    void windowResets() throws InterruptedException {
        RateLimiter limiter = new RateLimiter(null);
        limiter.check("w", 1, Duration.ofMillis(50));
        Thread.sleep(80);
        limiter.check("w", 1, Duration.ofMillis(50));
    }

    @Test
    void fallsBackToMemoryWhenRedisIsDown() {
        LettuceConnectionFactory dead = new LettuceConnectionFactory("localhost", 1); // nothing listens on port 1
        dead.afterPropertiesSet();
        RateLimiter limiter = new RateLimiter(new StringRedisTemplate(dead));
        limiter.check("down", 1, Duration.ofMinutes(1));
        assertThatThrownBy(() -> limiter.check("down", 1, Duration.ofMinutes(1))).isInstanceOf(ApiException.class);
        dead.destroy();
    }
}
