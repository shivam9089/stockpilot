package com.stockpilot.transfer;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * REQUESTED ─approve─▶ APPROVED ─dispatch─▶ IN_TRANSIT ─receive─▶ RECEIVED
 *     │ └reject─▶ REJECTED     │
 *     └──cancel──▶ CANCELLED ◀─┘   (nothing can be cancelled once it has left the source)
 */
public enum TransferStatus {
    REQUESTED,
    APPROVED,
    IN_TRANSIT,
    RECEIVED,
    REJECTED,
    CANCELLED;

    private static final Map<TransferStatus, Set<TransferStatus>> ALLOWED = Map.of(
            REQUESTED, EnumSet.of(APPROVED, REJECTED, CANCELLED),
            APPROVED, EnumSet.of(IN_TRANSIT, CANCELLED),
            IN_TRANSIT, EnumSet.of(RECEIVED),
            RECEIVED, EnumSet.noneOf(TransferStatus.class),
            REJECTED, EnumSet.noneOf(TransferStatus.class),
            CANCELLED, EnumSet.noneOf(TransferStatus.class));

    public boolean canMoveTo(TransferStatus next) {
        return ALLOWED.get(this).contains(next);
    }
}
