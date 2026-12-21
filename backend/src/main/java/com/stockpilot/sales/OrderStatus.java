package com.stockpilot.sales;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Order lifecycle. Every status change goes through {@link #canMoveTo}, so an illegal move
 * (paying a cancelled order, cancelling twice) is a 409 INVALID_STATE_TRANSITION, not a corrupt row.
 *
 * <pre>
 * DRAFT ──reserve──▶ RESERVED ──pay──▶ PAID ──return──▶ PARTIALLY_RETURNED ──return──▶ RETURNED
 *   │  └──────────pay──────────────────▲ │                     │
 *   └──cancel──▶ CANCELLED ◀──cancel─────┴─(manager, nothing returned yet)
 * </pre>
 */
public enum OrderStatus {
    DRAFT,
    RESERVED,
    PAID,
    PARTIALLY_RETURNED,
    RETURNED,
    CANCELLED;

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED = Map.of(
            DRAFT, EnumSet.of(RESERVED, PAID, CANCELLED),
            RESERVED, EnumSet.of(PAID, CANCELLED),
            PAID, EnumSet.of(PARTIALLY_RETURNED, RETURNED, CANCELLED),
            PARTIALLY_RETURNED, EnumSet.of(PARTIALLY_RETURNED, RETURNED),
            RETURNED, EnumSet.noneOf(OrderStatus.class),
            CANCELLED, EnumSet.noneOf(OrderStatus.class));

    public boolean canMoveTo(OrderStatus next) {
        return ALLOWED.get(this).contains(next);
    }

    /** Has an invoice: stock left the store and money came in. */
    public boolean isInvoiced() {
        return this == PAID || this == PARTIALLY_RETURNED || this == RETURNED;
    }
}
