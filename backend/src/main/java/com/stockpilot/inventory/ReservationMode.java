package com.stockpilot.inventory;

/**
 * Three ways to stop two checkouts selling the same last unit. Same contract, different locking;
 * all three are tested under contention and compared in docs/PERFORMANCE.md.
 */
public enum ReservationMode {
    /** Read, check, write with @Version; a lost race throws and the whole transaction is retried. */
    OPTIMISTIC,
    /** SELECT … FOR UPDATE first, so competitors wait instead of failing. */
    PESSIMISTIC,
    /** One UPDATE … WHERE available >= qty; the database does the check and the write atomically. */
    CONDITIONAL
}
