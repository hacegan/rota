package dev.rota.grpc;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * The gRPC adapter (incl. the generated stubs in dev.rota.grpc.v1) uses only the application use cases:
 * no solver/Timefold (that goes through SchedulingPort), no other adapter module, no GraphQL, no web.
 */
class GrpcArchitectureTest {

    private static final JavaClasses GRPC = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota.grpc");

    @Test
    void grpcMustNotDependOnOtherAdapterModules() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.solver..", "dev.rota.persistence..", "dev.rota.messaging..",
                        "dev.rota.projection..", "dev.rota.search..", "dev.rota.jobs..", "dev.rota.saga..",
                        "dev.rota.bff..", "dev.rota.bootstrap..");
        rule.check(GRPC);
    }

    @Test
    void grpcMustNotDependOnTimefoldGraphQlOrWeb() {
        ArchRule rule = noClasses().should().dependOnClassesThat()
                .resideInAnyPackage("ai.timefold..", "graphql..", "org.springframework.graphql..",
                        "org.springframework.web..", "jakarta.servlet..");
        rule.check(GRPC);
    }
}
