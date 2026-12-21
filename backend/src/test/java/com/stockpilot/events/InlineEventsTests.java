package com.stockpilot.events;

import org.springframework.test.context.TestPropertySource;

/** The same alert scenarios with {@code app.events.mode=inline}: no Kafka, the outbox feeds the handlers directly. */
@TestPropertySource(properties = "app.events.mode=inline")
class InlineEventsTests extends EventsAndAlertsTests {
}
