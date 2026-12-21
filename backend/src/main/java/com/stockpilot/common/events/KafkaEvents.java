package com.stockpilot.common.events;

import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.databind.ObjectMapper;

/**
 * Kafka wiring: one topic per event type (3 partitions, keyed by aggregate so each aggregate's
 * events stay ordered), and one listener in consumer group "stockpilot" that turns records back
 * into {@link DomainEvent}s for the {@link EventDispatcher}. A failing record is retried with
 * exponential back-off (about a minute in all), then logged and skipped; a dead-letter topic is
 * the next step if that ever matters. Off with {@code app.events.mode=inline} (see {@link InlineTransport}).
 */
@Configuration
@ConditionalOnProperty(name = "app.events.mode", havingValue = "kafka", matchIfMissing = true)
public class KafkaEvents {

    private static final Logger log = LoggerFactory.getLogger(KafkaEvents.class);

    @Bean
    KafkaAdmin.NewTopics stockpilotTopics() {
        return new KafkaAdmin.NewTopics(EventTypes.ALL.stream()
                .map(t -> TopicBuilder.name(t).partitions(3).replicas(1).build()).toArray(NewTopic[]::new));
    }

    @Bean
    OutboxTransport kafkaTransport(KafkaTemplate<String, String> kafka) {
        return new KafkaTransport(kafka);
    }

    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxElapsedTime(60_000);
        DefaultErrorHandler handler = new DefaultErrorHandler(
                (record, e) -> log.error("Giving up on event {} after retries: {}", record.value(), e.toString()), backOff);
        return handler;
    }

    @Bean
    Listener eventListener(EventDispatcher dispatcher, ObjectMapper json) {
        return new Listener(dispatcher, json);
    }

    public static class Listener {
        private final EventDispatcher dispatcher;
        private final ObjectMapper json;

        Listener(EventDispatcher dispatcher, ObjectMapper json) {
            this.dispatcher = dispatcher;
            this.json = json;
        }

        @KafkaListener(topics = {EventTypes.STOCK_CHANGED, EventTypes.ALERT_RAISED, EventTypes.EXPIRY_DIGEST},
                groupId = "stockpilot")
        public void on(String value) {
            dispatcher.dispatch(json.readValue(value, DomainEvent.class));
        }
    }
}
