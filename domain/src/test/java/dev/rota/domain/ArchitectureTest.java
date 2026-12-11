package dev.rota.domain;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ArchitectureTest {

    @Test
    void domainMustNotDependOnSpring() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAPackage("..org.springframework..");
        rule.check(domainClasses);
    }

    @Test
    void domainMustNotDependOnTimefold() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAPackage("ai.timefold..");
        rule.check(domainClasses);
    }

    /** P09: persistence stays in the persistence module. */
    @Test
    void domainMustNotDependOnJpa() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("jakarta.persistence..", "org.hibernate..", "org.flywaydb..");
        rule.check(domainClasses);
    }

    /** P10: domain events are plain records; messaging stays in the messaging module. */
    @Test
    void domainMustNotDependOnKafka() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("org.apache.kafka..", "org.springframework.kafka..");
        rule.check(domainClasses);
    }

    /** P12: the Redis cache lives in the projection module. */
    @Test
    void domainMustNotDependOnRedis() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("org.springframework.data.redis..", "io.lettuce..", "redis.clients..");
        rule.check(domainClasses);
    }

    /** P13: Elasticsearch lives in the search module. */
    @Test
    void domainMustNotDependOnElasticsearch() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("co.elastic..", "org.elasticsearch..", "org.springframework.data.elasticsearch..");
        rule.check(domainClasses);
    }

    /** P14: the job dossier store (MongoDB) lives in the jobs module. */
    @Test
    void domainMustNotDependOnMongo() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("com.mongodb..", "org.bson..", "org.springframework.data.mongodb..");
        rule.check(domainClasses);
    }

    /** P14: the job queue (RabbitMQ) lives in the jobs module. */
    @Test
    void domainMustNotDependOnRabbit() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("com.rabbitmq..", "org.springframework.amqp..");
        rule.check(domainClasses);
    }

    /** P15: Resilience4j lives in the saga module. */
    @Test
    void domainMustNotDependOnResilience4j() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat().resideInAPackage("io.github.resilience4j..");
        rule.check(domainClasses);
    }

    /** P22: gRPC / protobuf live in the grpc module (incl. its generated stubs). */
    @Test
    void domainMustNotDependOnGrpc() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("io.grpc..", "com.google.protobuf..", "dev.rota.grpc..");
        rule.check(domainClasses);
    }

    /** P22: GraphQL lives in the bff module. */
    @Test
    void domainMustNotDependOnGraphQl() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("graphql..", "org.springframework.graphql..", "dev.rota.bff..");
        rule.check(domainClasses);
    }

    /** P23: the AWS SDK (S3 on LocalStack) lives in the aws module. */
    @Test
    void domainMustNotDependOnAwsSdk() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("software.amazon.awssdk..", "dev.rota.aws..");
        rule.check(domainClasses);
    }

    /** P24/P25: Spring AI (vector store, embeddings, chat, MCP) lives in the knowledge and ai modules. */
    @Test
    void domainMustNotDependOnSpringAi() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("org.springframework.ai..", "ai.onnxruntime..", "ai.djl..", "com.pgvector..",
                        "dev.rota.knowledge..", "dev.rota.ai..", "io.modelcontextprotocol..", "com.networknt..");
        rule.check(domainClasses);
    }

    /** P27: the domain knows nothing of the legacy HR export (ACL) or of the edge gateway. */
    @Test
    void domainMustNotDependOnAclOrGateway() {
        JavaClasses domainClasses = new ClassFileImporter().importPackages("dev.rota.domain");
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.acl..", "dev.rota.gateway..", "org.springframework.cloud..");
        rule.check(domainClasses);
    }
}
