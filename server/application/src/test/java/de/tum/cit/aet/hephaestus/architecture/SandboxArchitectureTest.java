package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.type;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.NamedInterface;

/** Architecture tests for the sandbox module boundaries. */
class SandboxArchitectureTest extends HephaestusArchitectureTest {

    @Test
    void applicationMustNotUseADockerSandboxClient() {
        noClasses()
                .should()
                .dependOnClassesThat()
                .resideInAPackage("com.github.dockerjava..")
                .because("The server must not launch containers")
                .check(classes);
    }

    @Nested
    class SpiIsolation {

        @Test
        void spiShouldNotDependOnSpring() {
            noClasses()
                    .that()
                    .resideInAPackage("..agentruns.sandbox.spi..")
                    .should()
                    // The package declaration names the module interface that the types belong to.
                    .dependOnClassesThat(
                            resideInAPackage("org.springframework..").and(not(type(NamedInterface.class))))
                    .because("SPI types must be framework-agnostic — no Spring annotations or imports")
                    .check(classes);
        }
    }

    @Nested
    class KubernetesIsolation {

        @Test
        void kubernetesClientOnlyInKubernetesPackage() {
            noClasses()
                    .that()
                    .resideOutsideOfPackages(
                            "..platform.backup.kubernetes..",
                            "..operations.release.kubernetes..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("io.fabric8..")
                    .because("Only backups and rollout identification use the Kubernetes API")
                    .check(classes);
        }

        @Test
        void backupScheduleClientNotImportedOutside() {
            noClasses()
                    .that()
                    .resideOutsideOfPackage("..platform.backup..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..platform.backup.kubernetes..")
                    .because("Only the BackupSchedules interface should be used outside the backup package")
                    .check(classes);
        }

    }
}
