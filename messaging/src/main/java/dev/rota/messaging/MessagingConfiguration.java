package dev.rota.messaging;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Outbox relay + Kafka producer, only under Spring profile {@code events} (which also needs
 * {@code postgres}: the DataSource and transaction manager come from the persistence module).
 * Wired by hand with spring-kafka; no Spring Boot Kafka auto-configuration (same approach as P09).
 *
 * <p>Properties (defaults in brackets):
 * <ul>
 *   <li>{@code rota.kafka.bootstrap-servers} [localhost:9092]</li>
 *   <li>{@code rota.events.topic} [rota.Roster.events]: the same topic the Debezium EventRouter
 *       routes Roster events to (P11), so switching the relay does not move consumers</li>
 *   <li>{@code rota.kafka.send-timeout} [PT10S]: wait for the broker ack per record</li>
 *   <li>{@code rota.kafka.max-block} [PT5S]: producer max.block.ms (metadata wait when Kafka is down)</li>
 *   <li>{@code rota.outbox.batch-size} [50], {@code rota.outbox.poll-interval} [PT1S],
 *       {@code rota.outbox.polling-enabled} [true]</li>
 *   <li>{@code rota.outbox.relay} [polling]: {@code polling} | {@code cdc} ({@link OutboxRelayMode})</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Profile("events")
public class MessagingConfiguration {

    /** Producer settings: acks=all + idempotence; bounded waits so "Kafka down" fails fast. */
    public static Map<String, Object> producerProperties(String bootstrapServers, Duration maxBlock,
                                                         Duration requestTimeout) {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, (int) maxBlock.toMillis());
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) requestTimeout.toMillis());
        // delivery.timeout.ms must be >= linger.ms + request.timeout.ms
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) requestTimeout.toMillis() * 2);
        return props;
    }

    @Bean
    DefaultKafkaProducerFactory<String, String> rotaKafkaProducerFactory(
            @Value("${rota.kafka.bootstrap-servers:localhost:9092}") String bootstrapServers,
            @Value("${rota.kafka.max-block:PT5S}") String maxBlock,
            @Value("${rota.kafka.send-timeout:PT10S}") String sendTimeout) {
        Duration send = Duration.parse(sendTimeout);
        return new DefaultKafkaProducerFactory<>(producerProperties(bootstrapServers, Duration.parse(maxBlock),
                send.dividedBy(2)));
    }

    @Bean
    KafkaTemplate<String, String> rotaKafkaTemplate(DefaultKafkaProducerFactory<String, String> rotaKafkaProducerFactory) {
        return new KafkaTemplate<>(rotaKafkaProducerFactory);
    }

    @Bean
    KafkaEventSender kafkaEventSender(KafkaTemplate<String, String> rotaKafkaTemplate,
                                      @Value("${rota.events.topic:rota.Roster.events}") String topic,
                                      @Value("${rota.kafka.send-timeout:PT10S}") String sendTimeout) {
        return new KafkaEventSender(rotaKafkaTemplate, topic, Duration.parse(sendTimeout));
    }

    @Bean
    OutboxRelay outboxRelay(DataSource dataSource, PlatformTransactionManager transactionManager,
                            KafkaEventSender kafkaEventSender,
                            @Value("${rota.outbox.batch-size:50}") int batchSize) {
        return new OutboxRelay(dataSource, transactionManager, kafkaEventSender, batchSize);
    }

    /**
     * The poller runs only with {@code rota.outbox.relay=polling} (default). With {@code cdc} Debezium
     * publishes the rows (ADR 0003) and the loop is built disabled, so no row goes out twice.
     */
    @Bean
    OutboxPollingLoop outboxPollingLoop(OutboxRelay outboxRelay,
                                        @Value("${rota.outbox.poll-interval:PT1S}") String pollInterval,
                                        @Value("${rota.outbox.polling-enabled:true}") boolean enabled,
                                        @Value("${rota.outbox.relay:polling}") String relay) {
        boolean polling = OutboxRelayMode.parse(relay) == OutboxRelayMode.POLLING;
        return new OutboxPollingLoop(outboxRelay, Duration.parse(pollInterval), enabled && polling);
    }
}
