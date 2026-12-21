package com.stockpilot.inventory;

import java.time.LocalDate;

/** Holds {@code qty} units of one variant in one store, or reports that there isn't enough sellable stock. */
interface ReservationStrategy {

    ReservationMode mode();

    /**
     * Must run inside a transaction. Sellable = on_hand - reserved - units in expired batches.
     *
     * @return false if not enough sellable stock (nothing changed); true if reserved
     */
    boolean tryReserve(long orgId, long storeId, long variantId, int qty, LocalDate today);
}
