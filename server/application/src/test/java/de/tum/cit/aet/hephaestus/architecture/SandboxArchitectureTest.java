package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Which code can reach a container or Kubernetes API. */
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
    class KubernetesIsolation {

        @Test
        void kubernetesClientOnlyInKubernetesPackage() {
            noClasses()
                    .that()
                    .resideOutsideOfPackages(
                            "..operations.health.backup.kubernetes..", "..operations.releases.kubernetes..")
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
                    .resideOutsideOfPackage("..operations.health.backup..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..operations.health.backup.kubernetes..")
                    .because("Only the BackupSchedules interface should be used outside the backup package")
                    .check(classes);
        }
    }
}
