package dev.rota.aws;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** The S3 adapter uses only the ArtifactStore port: no solver/Timefold, no other adapter module, no web. */
class AwsArchitectureTest {

    private static final JavaClasses AWS = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.aws");

    @Test
    void awsMustNotDependOnOtherAdapterModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.solver..", "dev.rota.persistence..", "dev.rota.messaging..",
                        "dev.rota.projection..", "dev.rota.search..", "dev.rota.jobs..", "dev.rota.saga..",
                        "dev.rota.grpc..", "dev.rota.bff..", "dev.rota.bootstrap..");
        rule.check(AWS);
    }

    @Test
    void awsMustNotDependOnTimefoldWebGrpcOrGraphQl() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "org.springframework.web..", "jakarta.servlet..",
                        "io.grpc..", "graphql..", "org.springframework.graphql..");
        rule.check(AWS);
    }
}
