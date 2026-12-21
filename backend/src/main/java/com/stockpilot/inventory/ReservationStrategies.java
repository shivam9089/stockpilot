package com.stockpilot.inventory;

import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** The three {@link ReservationStrategy} implementations. Each is small enough to read side by side. */
final class ReservationStrategies {

    private ReservationStrategies() {}

    @Component
    static class Optimistic implements ReservationStrategy {
        private final StockLevelRepository levels;
        private final BatchRepository batches;

        Optimistic(StockLevelRepository levels, BatchRepository batches) {
            this.levels = levels;
            this.batches = batches;
        }

        @Override
        public ReservationMode mode() {
            return ReservationMode.OPTIMISTIC;
        }

        @Override
        public boolean tryReserve(long orgId, long storeId, long variantId, int qty, LocalDate today) {
            StockLevel level = levels.findByStoreIdAndVariantId(storeId, variantId).orElse(null);
            if (level == null || level.getAvailable() - batches.expiredQty(storeId, variantId, today) < qty) return false;
            level.addReserved(qty);
            // Flush now: UPDATE … WHERE version = :read. If someone committed since we read, 0 rows
            // match and Hibernate throws, which ConcurrencyRetry turns into a fresh attempt.
            levels.flush();
            return true;
        }
    }

    @Component
    static class Pessimistic implements ReservationStrategy {
        private final StockLevelRepository levels;
        private final BatchRepository batches;

        Pessimistic(StockLevelRepository levels, BatchRepository batches) {
            this.levels = levels;
            this.batches = batches;
        }

        @Override
        public ReservationMode mode() {
            return ReservationMode.PESSIMISTIC;
        }

        @Override
        public boolean tryReserve(long orgId, long storeId, long variantId, int qty, LocalDate today) {
            StockLevel level = levels.lock(storeId, variantId).orElse(null); // waits for other holders
            if (level == null || level.getAvailable() - batches.expiredQty(storeId, variantId, today) < qty) return false;
            level.addReserved(qty);
            return true;
        }
    }

    @Component
    static class Conditional implements ReservationStrategy {
        private final StockLevelRepository levels;

        Conditional(StockLevelRepository levels) {
            this.levels = levels;
        }

        @Override
        public ReservationMode mode() {
            return ReservationMode.CONDITIONAL;
        }

        @Override
        public boolean tryReserve(long orgId, long storeId, long variantId, int qty, LocalDate today) {
            return levels.reserveIfAvailable(orgId, storeId, variantId, qty, today) == 1;
        }
    }
}
