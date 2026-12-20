package com.stockpilot.common.events;

import java.util.List;

/** Event types double as Kafka topic names. */
public final class EventTypes {

    /** On-hand changed for one (store, variant). Key: storeId:variantId. */
    public static final String STOCK_CHANGED = "stock.changed";
    /** A new open alert. Key: alert id. */
    public static final String ALERT_RAISED = "alert.raised";
    /** The nightly expiry scan found new expiring/expired batches in a store. Key: store id. */
    public static final String EXPIRY_DIGEST = "expiry.digest";

    public static final List<String> ALL = List.of(STOCK_CHANGED, ALERT_RAISED, EXPIRY_DIGEST);

    private EventTypes() {}
}
