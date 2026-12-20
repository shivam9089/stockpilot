package com.stockpilot.common.persistence;

import com.stockpilot.common.error.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Component;

/**
 * Re-runs a whole transaction when it loses a race: an optimistic @Version check failed, or
 * Postgres picked it as a deadlock victim. The work passed in must open its own transaction
 * (TransactionTemplate), because a failed transaction can't be continued, only repeated.
 * After the last attempt the caller gets 409 CONCURRENT_UPDATE.
 */
@Component
public class ConcurrencyRetry {

    private static final Logger log = LoggerFactory.getLogger(ConcurrencyRetry.class);

    private final int attempts;
    private final Counter retries;
    private final Counter exhausted;

    public ConcurrencyRetry(@Value("${app.concurrency.attempts:3}") int attempts, MeterRegistry meters) {
        this.attempts = attempts;
        this.retries = meters.counter("stockpilot.tx.retries");
        this.exhausted = meters.counter("stockpilot.tx.retries.exhausted");
    }

    public <T> T run(Supplier<T> transaction) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.get();
            } catch (ConcurrencyFailureException e) {
                if (attempt >= attempts) {
                    exhausted.increment();
                    log.info("Giving up after {} attempts: {}", attempt, e.getClass().getSimpleName());
                    throw ApiException.conflict("CONCURRENT_UPDATE",
                            "Several people are changing this stock at once. Try again");
                }
                retries.increment();
                backOff(attempt);
            }
        }
    }

    /** Random wait that grows with each attempt, so the losers don't all collide again. */
    private static void backOff(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(5, 20L * attempt + 6));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
