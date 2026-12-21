package com.stockpilot.common.events;

import java.util.List;

/**
 * Where {@link OutboxPublisher} delivers outbox rows: Kafka ({@code app.events.mode=kafka}, the default) or straight
 * to the {@link EventDispatcher} in this process ({@code inline}, for hosting without a broker).
 */
public interface OutboxTransport {

    record Row(long id, String type, String key, String payload, int attempts) {}

    /** Delivered = how many rows from the start went out, in order. The row after them failed with {@code error} (null if all went). */
    record Result(int delivered, Exception error) {}

    /** Delivers the rows in order, stopping at the first failure, so one aggregate's events never overtake each other. */
    Result deliver(List<Row> rows);
}
