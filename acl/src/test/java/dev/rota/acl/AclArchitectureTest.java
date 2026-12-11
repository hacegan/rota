package dev.rota.acl;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P27 (ADR 0016): the legacy model stays inside the ACL; the ACL depends only on the domain. */
class AclArchitectureTest {

    private static final String LEGACY = "dev.rota.acl.legacy..";
    private static final JavaClasses ACL = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.rota");

    @Test
    void legacyTypesAreOnlyUsedInsideTheAcl() {
        classes().that().resideInAPackage(LEGACY).should().onlyBeAccessed().byAnyPackage("dev.rota.acl..").check(ACL);
        noClasses().that().resideOutsideOfPackage("dev.rota.acl..").should().dependOnClassesThat().resideInAPackage(LEGACY).check(ACL);
    }

    @Test
    void noPublicAclSignatureMentionsALegacyType() {
        List<String> leaks = new ArrayList<>();
        for (JavaClass type : ACL) {
            if (!type.getPackageName().equals("dev.rota.acl") || !type.getModifiers().contains(JavaModifier.PUBLIC)) {
                continue;
            }
            for (JavaMethod method : type.getMethods()) {
                if (!method.getModifiers().contains(JavaModifier.PUBLIC)) {
                    continue;
                }
                List<JavaClass> signature = new ArrayList<>(method.getRawParameterTypes());
                signature.add(method.getRawReturnType());
                for (JavaClass used : signature) {
                    if (used.getPackageName().startsWith("dev.rota.acl.legacy")) {
                        leaks.add(method.getFullName());
                    }
                }
            }
        }
        assertTrue(leaks.isEmpty(), "legacy types in public ACL signatures: " + leaks);
    }

    @Test
    void aclDependsOnlyOnTheDomain() {
        noClasses().that().resideInAPackage("dev.rota.acl..").should().dependOnClassesThat()
                .resideInAnyPackage("dev.rota.application..", "dev.rota.solver..", "dev.rota.persistence..", "dev.rota.bootstrap..",
                        "dev.rota.messaging..", "dev.rota.ai..", "dev.rota.bff..", "org.springframework..", "ai.timefold..")
                .check(ACL);
    }
}
