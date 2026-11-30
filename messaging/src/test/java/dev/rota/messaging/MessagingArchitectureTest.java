package dev.rota.messaging;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The relay only knows outbox rows and Kafka: no other Rota module, no solver, no JPA. That keeps
 * it replaceable by a CDC connector reading the same table (ADR 0002).
 */
class MessagingArchitectureTest {

    private static final JavaClasses MESSAGING = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.messaging");

    @Test
    void messagingMustNotDependOnOtherRotaModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.domain..", "dev.rota.application..", "dev.rota.solver..",
                        "dev.rota.persistence..", "dev.rota.bootstrap..");
        rule.check(MESSAGING);
    }

    @Test
    void messagingMustNotDependOnTimefoldOrJpa() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "jakarta.persistence..", "org.hibernate..");
        rule.check(MESSAGING);
    }
}
