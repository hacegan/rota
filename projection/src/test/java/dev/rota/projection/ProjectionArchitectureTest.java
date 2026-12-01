package dev.rota.projection;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The read side only knows Kafka records, its own tables and Redis: no write-side module, no
 * solver, no JPA, no web. It can be moved to its own process without touching the write side.
 */
class ProjectionArchitectureTest {

    private static final JavaClasses PROJECTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.projection");

    @Test
    void projectionMustNotDependOnOtherRotaModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.domain..", "dev.rota.application..", "dev.rota.solver..",
                        "dev.rota.persistence..", "dev.rota.messaging..", "dev.rota.bootstrap..");
        rule.check(PROJECTION);
    }

    @Test
    void projectionMustNotDependOnTimefoldJpaOrWeb() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "jakarta.persistence..", "org.hibernate..",
                        "org.springframework.web..");
        rule.check(PROJECTION);
    }
}
