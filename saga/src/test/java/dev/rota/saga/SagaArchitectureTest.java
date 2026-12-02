package dev.rota.saga;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The saga uses the application ports, the messaging EventSender, persistence EventPayloads, JDBC,
 * MongoDB and Resilience4j. Kafka stays behind EventSender; no solver/Timefold (it goes through
 * SchedulingPort), no JPA, no web, no other read-side or jobs module.
 */
class SagaArchitectureTest {

    private static final JavaClasses SAGA = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.saga");

    @Test
    void sagaMustNotDependOnOtherAdapterModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.solver..", "dev.rota.projection..", "dev.rota.search..",
                        "dev.rota.jobs..", "dev.rota.bootstrap..");
        rule.check(SAGA);
    }

    @Test
    void sagaMustNotDependOnTimefoldJpaWebKafkaClientsRedisElasticsearchOrRabbit() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "jakarta.persistence..", "org.hibernate..",
                        "org.springframework.web..", "org.apache.kafka..", "org.springframework.kafka..",
                        "org.springframework.data.redis..", "io.lettuce..", "co.elastic..", "org.elasticsearch..",
                        "com.rabbitmq..", "org.springframework.amqp..");
        rule.check(SAGA);
    }
}
