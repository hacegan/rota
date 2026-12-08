package dev.rota.bff;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The GraphQL BFF uses only the application use cases: no solver/Timefold, no other adapter module and no
 * gRPC (the BFF calls the use cases in-process, ADR 0009).
 */
class BffArchitectureTest {

    private static final JavaClasses BFF = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.bff");

    @Test
    void bffMustNotDependOnOtherAdapterModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.solver..", "dev.rota.persistence..", "dev.rota.messaging..",
                        "dev.rota.projection..", "dev.rota.search..", "dev.rota.jobs..", "dev.rota.saga..",
                        "dev.rota.grpc..", "dev.rota.bootstrap..");
        rule.check(BFF);
    }

    @Test
    void bffMustNotDependOnTimefoldOrGrpc() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "io.grpc..", "com.google.protobuf..");
        rule.check(BFF);
    }
}
