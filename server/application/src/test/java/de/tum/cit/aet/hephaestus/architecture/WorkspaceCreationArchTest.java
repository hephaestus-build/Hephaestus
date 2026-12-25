package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.events.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudget;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A workspace is created in one place (ADR 0099, rule 4): {@link Workspace#create} sets what every new workspace starts
 * with, no production class outside {@link Workspace} calls its constructor, and one method of {@link WorkspaceService}
 * calls the factory.
 */
class WorkspaceCreationArchTest extends HephaestusArchitectureTest {

    @Test
    void shouldConstructAWorkspaceOnlyInsideWorkspace() {
        assertThat(constructions(classes)).isEmpty();
    }

    @Test
    void shouldCreateAndAnnounceEveryTeamWorkspaceInOneMethod() {
        // The announcement copies the practice catalog, so a second creating method could forget it.
        assertThat(creators(classes)).singleElement().satisfies(creator -> {
            assertThat(creator.getOwner().isEquivalentTo(WorkspaceService.class))
                    .as("%s belongs to WorkspaceService", creator.getFullName())
                    .isTrue();
            assertThat(creator.getConstructorCallsFromSelf())
                    .as("%s announces the workspace", creator.getFullName())
                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(WorkspaceCreatedEvent.class));
        });
    }

    @Test
    void shouldFindAConstructionOutsideWorkspace() {
        JavaClasses fixtures = new ClassFileImporter().importClasses(Workspace.class, Builds.class);

        assertThat(constructions(fixtures)).singleElement().asString().contains(Builds.class.getName());
    }

    @Test
    void shouldFindASecondCreator() {
        JavaClasses fixtures =
                new ClassFileImporter().importClasses(Workspace.class, WorkspaceService.class, Creates.class);

        assertThat(creators(fixtures))
                .extracting(creator -> creator.getOwner().getSimpleName())
                .containsExactlyInAnyOrder("WorkspaceService", "Creates");
    }

    private static Set<JavaCodeUnit> creators(JavaClasses types) {
        return types.stream()
                .flatMap(type -> type.getCodeUnits().stream())
                .filter(unit -> Stream.concat(
                                unit.getMethodCallsFromSelf().stream(), unit.getMethodReferencesFromSelf().stream())
                        .anyMatch(access -> access.getTargetOwner().isEquivalentTo(Workspace.class)
                                && access.getName().equals("create")))
                .collect(Collectors.toSet());
    }

    private static List<String> constructions(JavaClasses types) {
        return types.stream()
                .filter(type -> !type.isEquivalentTo(Workspace.class))
                .flatMap(type -> type.getConstructorCallsFromSelf().stream())
                .filter(call -> call.getTargetOwner().isEquivalentTo(Workspace.class))
                .map(call -> call.getOrigin().getFullName() + " constructs a Workspace; use Workspace.create "
                        + call.getSourceCodeLocation())
                .toList();
    }

    static class Creates {
        Workspace workspace() {
            return Workspace.create("slug", "Name", "account", AccountType.ORG, NewWorkspaceBudget.NOT_SET);
        }
    }

    static class Builds {
        Workspace workspace() {
            var workspace = new Workspace();
            workspace.setAccountType(AccountType.ORG);
            return workspace;
        }
    }
}
