package dev.rota.search;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Elasticsearch search projection (P13), only under Spring profile {@code search}, which also
 * needs {@code postgres} (documents are built from the roster tables and the read model).
 * Wired by hand like P10-P12: spring-kafka listener container, plain HTTP to Elasticsearch.
 *
 * <p>Properties (defaults in brackets):
 * <ul>
 *   <li>{@code rota.kafka.bootstrap-servers} [localhost:9092]</li>
 *   <li>{@code rota.search.elasticsearch-url} [http://localhost:9200]</li>
 *   <li>{@code rota.search.group-id} [rota-search]: its own consumer group, so search and the
 *       P12 projection (rota-projection) each receive every event</li>
 *   <li>{@code rota.search.topic-pattern} [rota[.].+[.]events]: the routed topics</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Profile("search")
public class SearchConfiguration {

    /** Earliest + manual commit per record; replays are harmless (same document id is overwritten). */
    static Map<String, Object> consumerProperties(String bootstrapServers, String groupId) {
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
    SearchIndex searchIndex(@Value("${rota.search.elasticsearch-url:http://localhost:9200}") String url) {
        return new SearchIndex(url);
    }

    @Bean
    RosterSearch rosterSearch(DataSource dataSource, SearchIndex searchIndex) {
        return new RosterSearch(dataSource, searchIndex);
    }

    /** SmartLifecycle bean: started with the context, stopped on shutdown. */
    @Bean
    KafkaMessageListenerContainer<String, String> searchListenerContainer(
            RosterSearch rosterSearch,
            @Value("${rota.kafka.bootstrap-servers:localhost:9092}") String bootstrapServers,
            // [.] instead of \. : Spring 6.2+ placeholders treat backslash as an escape character
            @Value("${rota.search.topic-pattern:rota[.].+[.]events}") String topicPattern,
            @Value("${rota.search.group-id:rota-search}") String groupId) {
        ContainerProperties container = new ContainerProperties(Pattern.compile(topicPattern));
        container.setAckMode(ContainerProperties.AckMode.RECORD);
        container.setMessageListener(new SearchListener(rosterSearch));
        return new KafkaMessageListenerContainer<>(
                new DefaultKafkaConsumerFactory<>(consumerProperties(bootstrapServers, groupId)), container);
    }
}
