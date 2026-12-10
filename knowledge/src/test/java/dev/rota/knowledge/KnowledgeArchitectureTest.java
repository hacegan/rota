package dev.rota.knowledge;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** The RAG adapter uses only the application ports: no solver/Timefold, no other adapter module, no web, no AWS. */
class KnowledgeArchitectureTest {

    private static final JavaClasses KNOWLEDGE = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.knowledge");

    @Test
    void knowledgeMustNotDependOnOtherAdapterModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.solver..", "dev.rota.persistence..", "dev.rota.messaging..",
                        "dev.rota.projection..", "dev.rota.search..", "dev.rota.jobs..", "dev.rota.saga..",
                        "dev.rota.grpc..", "dev.rota.bff..", "dev.rota.aws..", "dev.rota.bootstrap..");
        rule.check(KNOWLEDGE);
    }

    @Test
    void knowledgeMustNotDependOnTimefoldWebOrAwsSdk() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "org.springframework.web..", "jakarta.servlet..",
                        "software.amazon.awssdk..", "io.grpc..", "graphql..");
        rule.check(KNOWLEDGE);
    }
}
