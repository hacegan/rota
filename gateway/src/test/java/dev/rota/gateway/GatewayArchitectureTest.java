package dev.rota.gateway;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** P27: the gateway is an edge process; it speaks HTTP to the API and imports no Rota module. */
class GatewayArchitectureTest {

    @Test
    void gatewayImportsNoRotaModule() {
        JavaClasses gateway = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("dev.rota.gateway");
        noClasses().should().dependOnClassesThat().resideInAnyPackage("dev.rota.domain..", "dev.rota.application..",
                "dev.rota.solver..", "dev.rota.persistence..", "dev.rota.bootstrap..", "dev.rota.ai..", "dev.rota.acl..")
                .check(gateway);
    }
}
