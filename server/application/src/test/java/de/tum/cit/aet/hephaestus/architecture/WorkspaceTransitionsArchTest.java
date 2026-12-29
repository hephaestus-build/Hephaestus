package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRODUCTION_SOURCES;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceTransitions;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceActivity;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** A second way out of ACTIVE could leave an old Slack answer authorized after a resume. */
class WorkspaceTransitionsArchTest extends HephaestusArchitectureTest {
    private static final Set<String> EXITS = Set.of("suspend", "close", "requestDeletion", "markPurged");

    @Test
    void shouldEndActivityOnlyThroughWorkspaceTransitions() {
        var calls = classes.stream()
                .flatMap(type -> Stream.concat(
                        type.getMethodCallsFromSelf().stream(), type.getMethodReferencesFromSelf().stream()))
                .toList();
        assertThat(calls.stream().filter(WorkspaceTransitionsArchTest::endsActivity))
                .extracting(call -> call.getOriginOwner().getName())
                .containsOnly(WorkspaceTransitions.class.getName());
        assertThat(calls.stream()
                        .filter(call -> call.getName().equals("workspaceLeftActive")
                                && call.getTargetOwner().isAssignableTo(WorkspaceActivity.class)))
                .singleElement()
                .satisfies(call -> assertThat(call.getOriginOwner().isEquivalentTo(WorkspaceTransitions.class))
                        .isTrue());
    }

    private static boolean endsActivity(JavaCodeUnitAccess<?> call) {
        return (EXITS.contains(call.getName()) && call.getTargetOwner().isAssignableTo(Workspace.class))
                || (call.getName().equals("suspendPersonalSpace")
                        && call.getTargetOwner().isAssignableTo(WorkspaceRepository.class));
    }

    @Test
    void shouldWriteStatusOnlyAtConstructionOrInTheEntityTransition() {
        var workspace = classes.get(Workspace.class);
        assertThat(workspace.getField("status").getAccessesToSelf().stream()
                        .filter(access -> inProduction(access.getOriginOwner()))
                        .filter(access -> access.getAccessType() == JavaFieldAccess.AccessType.SET)
                        .filter(access -> !access.getOrigin().isConstructor()))
                .extracting(access -> access.getOrigin().getName())
                .containsExactly("moveTo");
        assertThat(
                        workspace
                                .getMethod("moveTo", Workspace.WorkspaceStatus.class, String.class)
                                .getAccessesToSelf()
                                .stream()
                                .filter(access -> inProduction(access.getOriginOwner())))
                .extracting(access -> access.getOrigin().getName())
                .containsOnly("pause", "close", "resume", "reopen", "markPurged");
        assertThat(workspace.getMethod("pause").getAccessesToSelf().stream()
                        .filter(access -> inProduction(access.getOriginOwner())))
                .extracting(access -> access.getOrigin().getName())
                .containsOnly("suspend", "requestDeletion");
    }

    // Include schema names, aliases, tuple assignments and a status after another column. A WHERE test is not a write.
    private static final Pattern STATUS_WRITE = Pattern.compile(
            "(?i)\\b(?:update|merge\\s+into|insert\\s+into)\\s+(?:only\\s+)?(?:\\w+\\s*\\.\\s*)*workspace\\b"
                    + "(?:\\s*\\*)?(?:\\s+(?:as\\s+)?\\w+)?(?:[^;]*?\\b(?:then|do)\\s+update)?\\s+set\\b"
                    + "(?:(?!\\b(?:where|from|returning)\\b|;).)*?\\bstatus\\s*(?:=|[,\\)])");

    @Test
    void shouldWriteStatusInSqlOnlyToSuspendAPersonalSpace() throws IOException {
        var writers = new ArrayList<String>();
        for (var type : classes) {
            for (var method : type.getMethods()) {
                for (String sql : SourceSql.annotationSql(method, false)) {
                    STATUS_WRITE
                            .matcher(sql.replace("\"", ""))
                            .results()
                            .forEach(match -> writers.add(method.getFullName()));
                }
            }
        }
        for (var root : PRODUCTION_SOURCES) {
            try (var paths = Files.walk(root)) {
                for (var file :
                        paths.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String source = Files.readString(file);
                    for (String sql : SourceSql.statements(SourceSql.withoutQueryAnnotations(source))) {
                        if (STATUS_WRITE.matcher(sql.replace("\"", "")).find()) writers.add(file.toString());
                    }
                }
            }
        }
        assertThat(writers).containsExactly(WorkspaceRepository.class.getName() + ".suspendPersonalSpace(long)");
    }
}
