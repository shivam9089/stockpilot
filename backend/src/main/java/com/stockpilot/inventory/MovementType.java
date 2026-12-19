package com.stockpilot.inventory;

/** Why stock moved. Later weeks add SALE, RETURN, PURCHASE_RECEIPT, TRANSFER_*, EXPIRY_WRITE_OFF postings. */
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
