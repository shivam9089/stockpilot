package com.stockpilot.purchasing;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * DRAFT ─send─▶ SENT ─receive─▶ PARTIALLY_RECEIVED ─receive─▶ RECEIVED
 *   └─cancel─▶ CANCELLED ◀─cancel─┘        └─close (short)─▶ CLOSED
 */
public enum PoStatus {
    DRAFT,
    SENT,
    PARTIALLY_RECEIVED,
    RECEIVED,
    CLOSED,
    CANCELLED;

    private static final Map<PoStatus, Set<PoStatus>> ALLOWED = Map.of(
            DRAFT, EnumSet.of(SENT, CANCELLED),
            SENT, EnumSet.of(PARTIALLY_RECEIVED, RECEIVED, CANCELLED),
            PARTIALLY_RECEIVED, EnumSet.of(PARTIALLY_RECEIVED, RECEIVED, CLOSED),
            RECEIVED, EnumSet.noneOf(PoStatus.class),
            CLOSED, EnumSet.noneOf(PoStatus.class),
            CANCELLED, EnumSet.noneOf(PoStatus.class));

    public boolean canMoveTo(PoStatus next) {
        return ALLOWED.get(this).contains(next);
    }

    public boolean isOpen() {
        return this == DRAFT || this == SENT || this == PARTIALLY_RECEIVED;
    }
}
