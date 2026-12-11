package dev.rota.bootstrap;

import dev.rota.application.ArtifactStore;
import dev.rota.application.DomainEventPort;
import dev.rota.application.DownloadArtifact;
import dev.rota.application.ExportRoster;
import dev.rota.application.IngestKnowledge;
import dev.rota.application.KnowledgeStore;
import dev.rota.application.SearchKnowledge;
import dev.rota.knowledge.KnowledgeConfiguration;
import dev.rota.application.RosterRepository;
import dev.rota.application.UnitOfWork;
import dev.rota.bff.RosterGraphQlController;
import dev.rota.grpc.SolverGrpcService;
import dev.rota.jobs.JobProcessor;
import dev.rota.jobs.JobStore;
import dev.rota.jobs.Jobs;
import dev.rota.messaging.OutboxPollingLoop;
import dev.rota.messaging.OutboxRelay;
import dev.rota.persistence.OutboxEventWriter;
import dev.rota.projection.ReadRosters;
import dev.rota.saga.PublishRepairSaga;
import dev.rota.saga.SagaResilience;
import dev.rota.saga.SagaStore;
import dev.rota.saga.Sagas;
import dev.rota.search.RosterSearch;
import dev.rota.search.SearchIndex;
import com.mongodb.client.MongoClient;
import io.grpc.Server;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.ExecutionGraphQlService;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Without profile "postgres" the API keeps the P06-P08 in-memory store and needs no database. */
@SpringBootTest
class DefaultProfileWiringTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void rosterRepositoryIsInMemory() {
        assertInstanceOf(InMemoryRosterRepository.class, context.getBean(RosterRepository.class));
    }

    @Test
    void noDataSourceInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(DataSource.class).length);
    }

    /** P10: without profile "events" there is no outbox writer, no relay and no Kafka producer. */
    @Test
    void noEventBeansInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(OutboxEventWriter.class).length);
        assertEquals(0, context.getBeanNamesForType(OutboxRelay.class).length);
        assertEquals(0, context.getBeanNamesForType(OutboxPollingLoop.class).length);
        assertEquals(0, context.getBeanNamesForType(KafkaTemplate.class).length);
        assertEquals(1, context.getBeanNamesForType(DomainEventPort.class).length);
        assertEquals(1, context.getBeanNamesForType(UnitOfWork.class).length);
    }

    /** P12: without profile "projection" there is no consumer, no Redis client and no read endpoint. */
    @Test
    void noProjectionBeansInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(ReadRosters.class).length);
        assertEquals(0, context.getBeanNamesForType(KafkaMessageListenerContainer.class).length);
        assertEquals(0, context.getBeanNamesForType(RedisConnectionFactory.class).length);
        assertEquals(0, context.getBeanNamesForType(ReadRosterController.class).length);
    }

    /** P13: without profile "search" there is no Elasticsearch client, no search consumer, no endpoints. */
    @Test
    void noSearchBeansInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(RosterSearch.class).length);
        assertEquals(0, context.getBeanNamesForType(SearchIndex.class).length);
        assertEquals(0, context.getBeanNamesForType(SearchController.class).length);
    }

    /** P14: without profile "jobs" there is no MongoDB client, no RabbitMQ connection, consumer or endpoints. */
    @Test
    void noJobsBeansInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(Jobs.class).length);
        assertEquals(0, context.getBeanNamesForType(JobStore.class).length);
        assertEquals(0, context.getBeanNamesForType(JobProcessor.class).length);
        assertEquals(0, context.getBeanNamesForType(MongoClient.class).length);
        assertEquals(0, context.getBeanNamesForType(ConnectionFactory.class).length);
        assertEquals(0, context.getBeanNamesForType(SimpleMessageListenerContainer.class).length);
        assertEquals(0, context.getBeanNamesForType(JobsController.class).length);
    }

    /** P15: without profile "saga" there is no saga store, orchestrator, Resilience4j guard or endpoint. */
    @Test
    void noSagaBeansInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(Sagas.class).length);
        assertEquals(0, context.getBeanNamesForType(SagaStore.class).length);
        assertEquals(0, context.getBeanNamesForType(PublishRepairSaga.class).length);
        assertEquals(0, context.getBeanNamesForType(SagaResilience.class).length);
        assertEquals(0, context.getBeanNamesForType(SagaController.class).length);
    }

    /** P22: without profiles "grpc" / "bff" there is no gRPC server, no GraphQL engine, no /graphql or GraphiQL. */
    @Test
    void noGrpcOrGraphQlInDefaultProfile() throws Exception {
        assertEquals(0, context.getBeanNamesForType(Server.class).length);
        assertEquals(0, context.getBeanNamesForType(SolverGrpcService.class).length);
        assertEquals(0, context.getBeanNamesForType(RosterGraphQlController.class).length);
        assertEquals(0, context.getBeanNamesForType(ExecutionGraphQlService.class).length);
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).build();
        // No GraphQL handler: Spring MVC answers 404 (or 405 from the static-resource fallback for POST).
        mockMvc.perform(post("/graphql").contentType("application/json").content("{\"query\":\"{ __typename }\"}"))
                .andExpect(status().is4xxClientError());
        mockMvc.perform(get("/graphiql"))
                .andExpect(status().isNotFound());
    }

    /** P23: without profile "aws" there is no S3 client, no artifact store, no export use cases, no endpoints. */
    @Test
    void noAwsBeansInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(S3Client.class).length);
        assertEquals(0, context.getBeanNamesForType(S3Presigner.class).length);
        assertEquals(0, context.getBeanNamesForType(ArtifactStore.class).length);
        assertEquals(0, context.getBeanNamesForType(ExportRoster.class).length);
        assertEquals(0, context.getBeanNamesForType(DownloadArtifact.class).length);
        assertEquals(0, context.getBeanNamesForType(ArtifactController.class).length);
    }

    /** P24: without profile "rag" there is no vector store, no embedding model, no pool, no knowledge endpoints. */
    @Test
    void noKnowledgeBeansInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(KnowledgeStore.class).length);
        assertEquals(0, context.getBeanNamesForType(IngestKnowledge.class).length);
        assertEquals(0, context.getBeanNamesForType(SearchKnowledge.class).length);
        assertEquals(0, context.getBeanNamesForType(KnowledgeConfiguration.KnowledgeDatabase.class).length);
        assertEquals(0, context.getBeanNamesForType(org.springframework.ai.embedding.EmbeddingModel.class).length);
        assertEquals(0, context.getBeanNamesForType(org.springframework.ai.vectorstore.VectorStore.class).length);
        assertEquals(0, context.getBeanNamesForType(KnowledgeController.class).length);
    }

    /** P25: without profile "ai" there is no AI service, no chat model, no tool callbacks and no MCP server. */
    @Test
    void noAiBeansInDefaultProfile() {
        assertEquals(0, context.getBeanNamesForType(dev.rota.ai.AiService.class).length);
        assertEquals(0, context.getBeanNamesForType(dev.rota.ai.AuditLog.class).length);
        assertEquals(0, context.getBeanNamesForType(org.springframework.ai.chat.model.ChatModel.class).length);
        assertEquals(0, context.getBeanNamesForType(org.springframework.ai.tool.ToolCallbackProvider.class).length);
        assertEquals(0, context.getBeanNamesForType(AiController.class).length);
        assertEquals(0, context.getBeanNamesForType(McpLoopbackFilter.class).length);
        // P27: no bounded solver pool, request-context filter or store breaker outside profile resilience
        assertEquals(0, context.getBeanNamesForType(dev.rota.application.SolverPool.class).length);
        assertEquals(0, context.getBeanNamesForType(RequestContextFilter.class).length);
        assertEquals(0, context.getBeanNamesForType(StorageCircuitBreaker.class).length);
        // P26: no LLM observability exporter outside profile llmobs
        assertEquals(0, context.getBeanNamesForType(LlmObsTelemetry.class).length);
        assertEquals(0, context.getBeanNamesForType(dev.rota.ai.AiTelemetry.class).length);
        for (String name : context.getBeanDefinitionNames()) {
            Class<?> type = context.getType(name);
            String typeName = type == null ? "" : type.getName();
            assertFalse(typeName.startsWith("io.modelcontextprotocol."), "MCP bean in default profile: " + name + " " + typeName);
        }
    }

    /** P16: without profile "obs" the solver is not wrapped and no /actuator endpoint is served. */
    @Test
    void noObservabilityInDefaultProfile() throws Exception {
        assertEquals(0, context.getBeanNamesForType(MeteredSchedulingPort.class).length);
        assertEquals(0, context.getBeanNamesForType(ObservabilityConfiguration.class).length);
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context).build();
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isNotFound());
    }
}
