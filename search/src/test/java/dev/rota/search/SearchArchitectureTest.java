package dev.rota.search;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The search side only knows Kafka records, SQL and the Elasticsearch REST API: no other Rota
 * module (not even the P12 projection), no solver, no JPA, no web, no Redis.
 */
class SearchArchitectureTest {

    private static final JavaClasses SEARCH = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.search");

    @Test
    void searchMustNotDependOnOtherRotaModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.domain..", "dev.rota.application..", "dev.rota.solver..",
                        "dev.rota.persistence..", "dev.rota.messaging..", "dev.rota.projection..",
                        "dev.rota.bootstrap..");
        rule.check(SEARCH);
    }

    @Test
    void searchMustNotDependOnTimefoldJpaWebOrRedis() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "jakarta.persistence..", "org.hibernate..",
                        "org.springframework.web..", "org.springframework.data.redis..", "io.lettuce..");
        rule.check(SEARCH);
    }
}
