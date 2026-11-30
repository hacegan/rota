package dev.rota.messaging;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Kafka producer adapter: key = aggregate id (per-roster ordering), value = the outbox JSON
 * payload, headers {@code eventId}, {@code eventType}, {@code aggregateType}. Blocks until the
 * broker acknowledges (acks=all, see MessagingConfiguration) or the timeout passes.
 */
public final class KafkaEventSender implements EventSender {

    public static final String HEADER_EVENT_ID = "eventId";
    public static final String HEADER_EVENT_TYPE = "eventType";
    public static final String HEADER_AGGREGATE_TYPE = "aggregateType";

    private final KafkaTemplate<String, String> template;
    private final String topic;
    private final Duration timeout;

    public KafkaEventSender(KafkaTemplate<String, String> template, String topic, Duration timeout) {
        this.template = Objects.requireNonNull(template, "template");
        this.topic = Objects.requireNonNull(topic, "topic");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    @Override
    public void send(OutboxRecord record) throws Exception {
        ProducerRecord<String, String> message = new ProducerRecord<>(topic, record.aggregateId(), record.payload());
        message.headers().add(HEADER_EVENT_ID, record.id().toString().getBytes(StandardCharsets.UTF_8));
        message.headers().add(HEADER_EVENT_TYPE, record.eventType().getBytes(StandardCharsets.UTF_8));
        message.headers().add(HEADER_AGGREGATE_TYPE, record.aggregateType().getBytes(StandardCharsets.UTF_8));
        template.send(message).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    public String topic() {
        return topic;
    }
}
