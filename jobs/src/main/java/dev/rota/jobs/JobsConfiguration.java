package dev.rota.jobs;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import dev.rota.application.RepairSickCall;
import dev.rota.application.SolveRoster;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

/**
 * Async jobs (P14), only under Spring profile {@code jobs}. Independent of {@code postgres}: the jobs
 * run the same use cases as the synchronous endpoints, against whatever roster store is active.
 * Wired by hand like P10-P13 (no Boot starters, so no RabbitMQ or MongoDB auto-configuration).
 *
 * <p>Properties (defaults in brackets):
 * <ul>
 *   <li>{@code rota.jobs.mongo-uri} [mongodb://localhost:27017], {@code rota.jobs.mongo-database} [rota]</li>
 *   <li>{@code rota.jobs.rabbit.host} [localhost], {@code rota.jobs.rabbit.port} [5672],
 *       {@code rota.jobs.rabbit.username}, {@code rota.jobs.rabbit.password}</li>
 *   <li>{@code rota.jobs.max-attempts} [3]: attempts before the message goes to rota.jobs.dlq</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Profile("jobs")
public class JobsConfiguration {

    @Bean(destroyMethod = "close")
    MongoClient jobsMongoClient(@Value("${rota.jobs.mongo-uri:mongodb://localhost:27017}") String uri) {
        return MongoClients.create(uri);
    }

    @Bean
    JobStore jobStore(MongoClient jobsMongoClient, @Value("${rota.jobs.mongo-database:rota}") String database) {
        return new JobStore(jobsMongoClient.getDatabase(database).getCollection(JobStore.COLLECTION));
    }

    @Bean
    CachingConnectionFactory jobsConnectionFactory(@Value("${rota.jobs.rabbit.host:localhost}") String host,
                                                   @Value("${rota.jobs.rabbit.port:5672}") int port,
                                                   @Value("${rota.jobs.rabbit.username}") String username,
                                                   @Value("${rota.jobs.rabbit.password}") String password) {
        CachingConnectionFactory factory = new CachingConnectionFactory(host, port);
        factory.setUsername(username);
        factory.setPassword(password);
        return factory;
    }

    /** Declares every Declarables bean (the two queues) when a connection opens. */
    @Bean
    RabbitAdmin jobsRabbitAdmin(ConnectionFactory jobsConnectionFactory) {
        return new RabbitAdmin(jobsConnectionFactory);
    }

    @Bean
    Declarables jobsQueues() {
        return JobQueue.declarables();
    }

    @Bean
    JobQueue jobQueue(ConnectionFactory jobsConnectionFactory, RabbitAdmin jobsRabbitAdmin) {
        return new JobQueue(new RabbitTemplate(jobsConnectionFactory), jobsRabbitAdmin);
    }

    @Bean
    Jobs jobs(JobStore jobStore, JobQueue jobQueue, Clock clock) {
        return new Jobs(jobStore, jobQueue, clock);
    }

    @Bean
    JobProcessor jobProcessor(JobStore jobStore, SolveRoster solveRoster, RepairSickCall repairSickCall, Clock clock,
                              @Value("${rota.jobs.max-attempts:3}") int maxAttempts) {
        return new JobProcessor(jobStore, solveRoster, repairSickCall, clock, maxAttempts);
    }

    /**
     * SmartLifecycle bean: consumes rota.jobs one message at a time. AUTO ack: success acks; an
     * exception rejects with requeue (retry), AmqpRejectAndDontRequeueException rejects without
     * requeue (dead-letter).
     */
    @Bean
    SimpleMessageListenerContainer jobsListenerContainer(ConnectionFactory jobsConnectionFactory, JobProcessor jobProcessor) {
        SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(jobsConnectionFactory);
        container.setQueueNames(JobQueue.QUEUE);
        container.setPrefetchCount(1);
        container.setDefaultRequeueRejected(true);
        container.setMessageListener(message -> jobProcessor.process(new String(message.getBody(), StandardCharsets.UTF_8)));
        return container;
    }
}
