package com.stockpilot.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.stockpilot.common.events.OutboxTransport.Row;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class InlineTransportTests {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final EventDispatcher dispatcher = mock(EventDispatcher.class);
    private final InlineTransport transport = new InlineTransport(dispatcher, json, mock(PlatformTransactionManager.class), 3);

    private Row row(long id, int attempts) {
        var event = new DomainEvent(UUID.randomUUID(), EventTypes.STOCK_CHANGED, 1, Instant.now(), Map.of("n", id));
        return new Row(id, event.type(), "k", json.writeValueAsString(event), attempts);
    }

    @Test
    void deliversInOrder() {
        var result = transport.deliver(List.of(row(1, 0), row(2, 0)));
        assertThat(result.delivered()).isEqualTo(2);
        assertThat(result.error()).isNull();
        var events = ArgumentCaptor.forClass(DomainEvent.class);
        verify(dispatcher, org.mockito.Mockito.times(2)).dispatch(events.capture());
        assertThat(events.getAllValues()).extracting(e -> e.longValue("n")).containsExactly(1L, 2L);
    }

    @Test
    void stopsAtAFailureSoLaterEventsWait() {
        doThrow(new IllegalStateException("boom")).when(dispatcher).dispatch(any());
        var result = transport.deliver(List.of(row(1, 0), row(2, 0)));
        assertThat(result.delivered()).isZero();
        assertThat(result.error()).hasMessage("boom");
        verify(dispatcher, org.mockito.Mockito.times(1)).dispatch(any());
    }

    @Test
    void givesUpOnAnEventAfterMaxAttempts() {
        doThrow(new IllegalStateException("boom")).when(dispatcher).dispatch(any());
        var result = transport.deliver(List.of(row(1, 2))); // this is the 3rd attempt of 3
        assertThat(result.delivered()).isEqualTo(1);
        assertThat(result.error()).isNull();
    }
}
