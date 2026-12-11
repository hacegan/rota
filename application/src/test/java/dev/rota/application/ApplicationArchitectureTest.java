package dev.rota.application;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Use cases and ports stay pure Java: no Spring, no Timefold, no JPA, no broker or store client. The domain module has the same
 * rules in its own ArchitectureTest.
 */
class ApplicationArchitectureTest {

    private static final JavaClasses APPLICATION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.application");

    @Test
    void applicationMustNotDependOnSpring() {
        ArchRule rule = noClasses().should().dependOnClassesThat().resideInAPackage("org.springframework..");
        rule.check(APPLICATION);
    }

    @Test
    void applicationMustNotDependOnTimefold() {
        ArchRule rule = noClasses().should().dependOnClassesThat().resideInAPackage("ai.timefold..");
        rule.check(APPLICATION);
    }

    @Test
    void applicationMustNotDependOnJpa() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("jakarta.persistence..", "org.hibernate..", "org.flywaydb..");
        rule.check(APPLICATION);
    }

    /** P10: event emission is a pure port; Kafka lives in the messaging module. */
    @Test
    void applicationMustNotDependOnKafka() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("org.apache.kafka..", "org.springframework.kafka..");
        rule.check(APPLICATION);
    }

    /** P12: the Redis cache lives in the projection module. */
    @Test
    void applicationMustNotDependOnRedis() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("org.springframework.data.redis..", "io.lettuce..", "redis.clients..");
        rule.check(APPLICATION);
    }

    /** P13: Elasticsearch lives in the search module. */
    @Test
    void applicationMustNotDependOnElasticsearch() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("co.elastic..", "org.elasticsearch..", "org.springframework.data.elasticsearch..");
        rule.check(APPLICATION);
    }

    @Test
    void applicationMustNotDependOnSolverPersistenceMessagingOrBootstrap() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.solver..", "dev.rota.persistence..", "dev.rota.messaging..",
                        "dev.rota.projection..", "dev.rota.search..", "dev.rota.jobs..", "dev.rota.saga..", "dev.rota.grpc..", "dev.rota.bff..", "dev.rota.aws..", "dev.rota.knowledge..", "dev.rota.ai..", "dev.rota.acl..", "dev.rota.gateway..",
                        "dev.rota.bootstrap..");
        rule.check(APPLICATION);
    }

    /** P14: the job dossier store (MongoDB) lives in the jobs module. */
    @Test
    void applicationMustNotDependOnMongo() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("com.mongodb..", "org.bson..", "org.springframework.data.mongodb..");
        rule.check(APPLICATION);
    }

    /** P14: the job queue (RabbitMQ) lives in the jobs module. */
    @Test
    void applicationMustNotDependOnRabbit() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("com.rabbitmq..", "org.springframework.amqp..");
        rule.check(APPLICATION);
    }

    /** P15: Resilience4j lives in the saga module. */
    @Test
    void applicationMustNotDependOnResilience4j() {
        ArchRule rule = noClasses().should().dependOnClassesThat().resideInAPackage("io.github.resilience4j..");
        rule.check(APPLICATION);
    }

    /** P22: gRPC / protobuf live in the grpc module (incl. its generated stubs). */
    @Test
    void applicationMustNotDependOnGrpc() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("io.grpc..", "com.google.protobuf..", "dev.rota.grpc..");
        rule.check(APPLICATION);
    }

    /** P22: GraphQL lives in the bff module. */
    @Test
    void applicationMustNotDependOnGraphQl() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("graphql..", "org.springframework.graphql..", "dev.rota.bff..");
        rule.check(APPLICATION);
    }

    /** P23: the AWS SDK lives in the aws module; ArtifactStore is a pure port. */
    @Test
    void applicationMustNotDependOnAwsSdk() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("software.amazon.awssdk..", "dev.rota.aws..");
        rule.check(APPLICATION);
    }

    /** P24/P25: Spring AI lives in the knowledge and ai modules; ports and use cases are pure. */
    @Test
    void applicationMustNotDependOnSpringAi() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("org.springframework.ai..", "ai.onnxruntime..", "ai.djl..", "com.pgvector..",
                        "dev.rota.knowledge..", "dev.rota.ai..", "io.modelcontextprotocol..", "com.networknt..");
        rule.check(APPLICATION);
    }

    /** P27: the legacy HR model (ACL) and the gateway never reach the application layer. */
    @Test
    void applicationMustNotDependOnAclOrGateway() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.acl..", "dev.rota.gateway..", "org.springframework.cloud..");
        rule.check(APPLICATION);
    }
}
