package dev.rota.projection;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * CQRS read side (P12), only under Spring profile {@code projection}, which also needs
 * {@code postgres} (DataSource, transaction manager and the V6 tables come from persistence).
 * Wired by hand: spring-kafka listener container + Spring Data Redis with Lettuce; no Boot
 * auto-configuration (same approach as P09/P10).
 *
 * <p>Properties (defaults in brackets):
 * <ul>
 *   <li>{@code rota.kafka.bootstrap-servers} [localhost:9092] (shared with profile events)</li>
 *   <li>{@code rota.projection.topic-pattern} [rota[.].+[.]events]: the routed topics
 *       (P11 EventRouter {@code rota.${routedByValue}.events}; the P10 poller writes rota.Roster.events)</li>
 *   <li>{@code rota.projection.group-id} [rota-projection]</li>
 *   <li>{@code rota.redis.host} [localhost], {@code rota.redis.port} [6379]</li>
 *   <li>{@code rota.projection.cache-ttl} [PT10M]</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Profile("projection")
public class ProjectionConfiguration {

    /** Earliest + manual commit per record: a crash replays, and processed_event makes replays no-ops. */
    public static Map<String, Object> consumerProperties(String bootstrapServers, String groupId) {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        // Pattern subscriptions see new topics only on a metadata refresh (default 5 min).
        props.put(ConsumerConfig.METADATA_MAX_AGE_CONFIG, 5000);
        return props;
    }

    @Bean
    ReadRosterStore readRosterStore(DataSource dataSource, PlatformTransactionManager transactionManager) {
        return new ReadRosterStore(dataSource, transactionManager);
    }

    @Bean
    LettuceConnectionFactory rotaRedisConnectionFactory(@Value("${rota.redis.host:localhost}") String host,
                                                        @Value("${rota.redis.port:6379}") int port) {
        return new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
    }

    @Bean
    StringRedisTemplate rotaRedisTemplate(LettuceConnectionFactory rotaRedisConnectionFactory) {
        return new StringRedisTemplate(rotaRedisConnectionFactory);
    }

    @Bean
    ReadRosterCache readRosterCache(StringRedisTemplate rotaRedisTemplate,
                                    @Value("${rota.projection.cache-ttl:PT10M}") String ttl) {
        return new ReadRosterCache(rotaRedisTemplate, Duration.parse(ttl));
    }

    @Bean
    ReadRosters readRosters(ReadRosterStore readRosterStore, ReadRosterCache readRosterCache) {
        return new ReadRosters(readRosterStore, readRosterCache);
    }

    /** SmartLifecycle bean: started with the context, stopped on shutdown. */
    @Bean
    KafkaMessageListenerContainer<String, String> projectionListenerContainer(
            ReadRosters readRosters,
            @Value("${rota.kafka.bootstrap-servers:localhost:9092}") String bootstrapServers,
            // [.] instead of \. : Spring 6.2+ placeholders treat backslash as an escape character
            @Value("${rota.projection.topic-pattern:rota[.].+[.]events}") String topicPattern,
            @Value("${rota.projection.group-id:rota-projection}") String groupId) {
        ContainerProperties container = new ContainerProperties(Pattern.compile(topicPattern));
        container.setAckMode(ContainerProperties.AckMode.RECORD);
        container.setMessageListener(new ProjectionListener(readRosters));
        return new KafkaMessageListenerContainer<>(
                new DefaultKafkaConsumerFactory<>(consumerProperties(bootstrapServers, groupId)), container);
    }
}
