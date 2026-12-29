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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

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

    // An assignment starts after SET or a comma. A previous value can include a subquery with its own WHERE.
    private static final Pattern STATUS_WRITE = Pattern.compile(
            "(?i)\\b(?:update(?:\\s+versioned)?|merge\\s+into|insert\\s+into)\\s+(?:only\\s+)?(?:\\w+\\s*\\.\\s*)*workspace\\b"
                    + "(?:\\s*\\*)?(?:\\s+(?:as\\s+)?\\w+)?(?:[^;]*?\\b(?:then|do)\\s+update)?\\s+set\\b"
                    + "(?:[^;]*,)?\\s*\\(?\\s*(?:\\w+\\s*\\.\\s*)?status\\s*(?:=|[,\\)])");

    private static Matcher statusWrites(String sql) {
        return STATUS_WRITE.matcher(sql.replace("\"", ""));
    }

    @Test
    void shouldFindAStatusAssignmentAfterASubquery() {
        assertThat(statusWrites("UPDATE workspace SET updated_at = (SELECT max(x) FROM t), status = ''")
                        .find())
                .isTrue();
        assertThat(statusWrites("UPDATE VERSIONED Workspace w SET w.status = :s")
                        .find())
                .isTrue();
        assertThat(statusWrites("UPDATE workspace SET updated_at = now() WHERE status = 'ACTIVE'")
                        .find())
                .isFalse();
    }

    @Test
    void shouldWriteStatusInJavaQueriesOnlyToSuspendAPersonalSpace() throws IOException {
        var writers = new ArrayList<String>();
        for (var type : classes) {
            for (var method : type.getMethods()) {
                for (String sql : SourceSql.annotationSql(method, false)) {
                    statusWrites(sql).results().forEach(match -> writers.add(method.getFullName()));
                }
            }
        }
        for (var root : PRODUCTION_SOURCES) {
            try (var paths = Files.walk(root)) {
                for (var file :
                        paths.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String source = Files.readString(file);
                    for (String sql : SourceSql.statements(SourceSql.withoutQueryAnnotations(source))) {
                        if (statusWrites(sql).find()) writers.add(file.toString());
                    }
                }
            }
        }
        assertThat(writers).containsExactly(WorkspaceRepository.class.getName() + ".suspendPersonalSpace(long)");
    }

    @Test
    void shouldNotChangeStatusInNewDatabaseScripts() throws Exception {
        var db = Path.of("src/main/resources/db");
        var writers = new ArrayList<Path>();
        try (var paths = Files.walk(db)) {
            for (var file : paths.filter(Files::isRegularFile).toList()) {
                String sql;
                if (file.toString().endsWith(".sql")) sql = Files.readString(file);
                else if (file.toString().endsWith(".xml")) sql = changelogSql(file);
                else continue;
                // Keep function bodies between dollar quotes. They can change the status too.
                statusWrites(sql.replaceAll("(?s)/\\*.*?\\*/|--[^\\r\\n]*", " "))
                        .results()
                        .forEach(match -> writers.add(db.relativize(file)));
            }
        }
        // This released migration set ACTIVE for workspaces that only GitHub had suspended.
        assertThat(writers)
                .containsExactly(Path.of("changelog/next/20261226101056-fix-github-suspension-stops-only-github.xml"));
    }

    /** Include Liquibase update elements as well as SQL text. */
    private static String changelogSql(Path file) throws Exception {
        var factory = DocumentBuilderFactory.newNSInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var root = factory.newDocumentBuilder().parse(file.toFile()).getDocumentElement();
        var sql = new StringBuilder(root.getTextContent());
        var updates = root.getElementsByTagNameNS("*", "update");
        for (int i = 0; i < updates.getLength(); i++) {
            var update = (Element) updates.item(i);
            var columns = update.getElementsByTagNameNS("*", "column");
            for (int j = 0; j < columns.getLength(); j++) {
                var column = (Element) columns.item(j);
                sql.append("\nUPDATE ")
                        .append(update.getAttribute("tableName"))
                        .append(" SET ")
                        .append(column.getAttribute("name"))
                        .append(" = ?;");
            }
        }
        return sql.toString();
    }
}
