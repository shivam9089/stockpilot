package com.stockpilot.inventory;

/** Why stock moved. PURCHASE_RECEIPT, TRANSFER_* and EXPIRY_WRITE_OFF postings arrive in Weeks 5-6. */
public enum MovementType {
    OPENING,
    ADJUSTMENT,
    SALE,
    RETURN,
    PURCHASE_RECEIPT,
    TRANSFER_OUT,
    TRANSFER_IN,
    EXPIRY_WRITE_OFF
}
