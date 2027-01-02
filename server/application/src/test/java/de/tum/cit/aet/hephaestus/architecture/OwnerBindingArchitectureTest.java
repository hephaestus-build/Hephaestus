package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.util.List;
import java.util.Set;
import java.util.function.LongConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RestController;

class OwnerBindingArchitectureTest extends HephaestusArchitectureTest {
    @Test
    void shouldBindTheOwnerBeforeCallingAnIntegration() {
        noOwnerBinding(
                        BASE_PACKAGE + ".context.entities.items.integrations..",
                        BASE_PACKAGE + ".context.entities.items.scm.domain..",
                        BASE_PACKAGE + ".context.integrations.figma..",
                        BASE_PACKAGE + ".context.integrations.git..",
                        BASE_PACKAGE + ".context.integrations.github..",
                        BASE_PACKAGE + ".context.integrations.gitlab..",
                        BASE_PACKAGE + ".context.integrations.outline..",
                        BASE_PACKAGE + ".context.integrations.slack.declaration..")
                .check(classes);
    }

    private static ArchRule noOwnerBinding(String... packages) {
        return noClasses()
                .that()
                .resideInAnyPackage(packages)
                .should()
                .dependOnClassesThat(belongToAnyOf(OwnerScope.class))
                .because("the caller binds the workspace before an integration runs");
    }

    @Test
    void shouldReserveJobBindingForAdmittedOperations() {
        assertThat(unauthorizedBindings(classes)).isEmpty();
    }

    @Test
    void shouldEnterAPersonalSpaceOnlyDuringItsErasure() {
        var scope = classes.get(WorkspaceLifecycleService.class.getPackageName() + ".PersonalSpaceErasureScope");
        var erasure = classes.get(WorkspaceLifecycleService.class).getMethod("erasePersonalSpace", long.class);
        assertThat(erasure.getOwner().isAnnotatedWith(OwnerScope.StoredOwnerOperation.class))
                .isTrue();
        assertThat(erasure.getOwner().isMetaAnnotatedWith(Controller.class)).isFalse();
        var callers = classes.stream()
                .flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                .filter(access -> access.getTargetOwner().equals(scope)
                        && access.getName().equals("inErasedPersonalSpace"))
                .map(access -> access.getOrigin())
                .toList();
        assertThat(callers).containsOnly(erasure);
    }

    @Test
    void shouldDetectCallsAndMethodReferencesFromAnUnmarkedCaller() {
        var fixture = new ClassFileImporter().importClasses(UnmarkedCaller.class, ControllerCaller.class);
        assertThat(unauthorizedBindings(fixture)).hasSize(5);
        var violations = noOwnerBinding(getClass().getPackageName())
                .evaluate(fixture)
                .getFailureReport()
                .getDetails();
        assertThat(violations)
                .anyMatch(line -> line.contains(OwnerScope.StoredOwnerOperation.class.getName()))
                .anyMatch(line -> line.contains(OwnerScope.class.getName() + ".ofJob("));
    }

    private static List<String> unauthorizedBindings(JavaClasses inspected) {
        return inspected.stream()
                .filter(type -> !type.isAnnotatedWith(OwnerScope.StoredOwnerOperation.class)
                        || type.isMetaAnnotatedWith(Controller.class))
                .flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                .filter(access -> access.getTargetOwner().isAssignableTo(ActorPlaces.class)
                        || (access.getTargetOwner().isAssignableTo(OwnerScope.class)
                                && Set.of("ofJob", "ofPerson", "ofWorkspaceJob", "inWorkspaceJob", "ofBoardJob")
                                        .contains(access.getName())))
                .map(access -> access.getDescription())
                .toList();
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class UnmarkedCaller {
        void changeOwner(OwnerScope owners, long id) {
            owners.ofJob(id);
            owners.ofWorkspaceJob(id);
        }

        void visitOtherOrganizations(ActorPlaces places) {
            places.inOrganizations(organization -> {});
        }

        LongConsumer changeOwnerLater(OwnerScope owners) {
            return owners::ofJob;
        }
    }

    @TestComponent
    @RestController
    @OwnerScope.StoredOwnerOperation
    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class ControllerCaller {
        void changeOwner(OwnerScope owners, long id) {
            owners.ofJob(id);
        }
    }
}
