package dev.rota.jobs;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The jobs side knows the use cases (application), RabbitMQ and MongoDB: no other adapter module,
 * no solver or Timefold (it goes through the use cases), no JPA, no web, no Kafka, Redis or Elasticsearch.
 */
class JobsArchitectureTest {

    private static final JavaClasses JOBS = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.jobs");

    @Test
    void jobsMustNotDependOnOtherAdapterModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.solver..", "dev.rota.persistence..", "dev.rota.messaging..",
                        "dev.rota.projection..", "dev.rota.search..", "dev.rota.bootstrap..");
        rule.check(JOBS);
    }

    @Test
    void jobsMustNotDependOnTimefoldJpaWebKafkaRedisOrElasticsearch() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "jakarta.persistence..", "org.hibernate..",
                        "org.springframework.web..", "org.apache.kafka..", "org.springframework.kafka..",
                        "org.springframework.data.redis..", "io.lettuce..", "co.elastic..", "org.elasticsearch..");
        rule.check(JOBS);
    }
}
