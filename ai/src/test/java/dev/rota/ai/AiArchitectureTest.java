package dev.rota.ai;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * P25: the AI layer only reads through application use cases. It cannot reach the solver (so a proposal can
 * never change a constraint), another adapter module, a database, the web layer, or any external model SDK.
 */
class AiArchitectureTest {

    private static final JavaClasses AI = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.ai");

    @Test
    void aiMustNotDependOnSolverOrOtherAdapters() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.solver..", "dev.rota.persistence..", "dev.rota.messaging..",
                        "dev.rota.projection..", "dev.rota.search..", "dev.rota.jobs..", "dev.rota.saga..",
                        "dev.rota.grpc..", "dev.rota.bff..", "dev.rota.aws..", "dev.rota.knowledge..", "dev.rota.bootstrap..",
                        "ai.timefold..");
        rule.check(AI);
    }

    @Test
    void aiMustNotUseWebDatabasesOrExternalModels() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("org.springframework.web..", "jakarta.servlet..", "org.springframework.jdbc..",
                        "java.sql..", "java.net.http..", "software.amazon.awssdk..",
                        "org.springframework.ai.openai..", "org.springframework.ai.anthropic..", "org.springframework.ai.ollama..",
                        "org.springframework.ai.vertexai..", "org.springframework.ai.azure..", "org.springframework.ai.bedrock..",
                        "org.springframework.ai.mistralai..",
                        // P26: telemetry is a port here; OpenTelemetry lives in bootstrap (profile llmobs)
                        "io.opentelemetry..");
        rule.check(AI);
    }
}
