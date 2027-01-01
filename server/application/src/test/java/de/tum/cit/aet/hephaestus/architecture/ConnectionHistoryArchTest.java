package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRODUCTION_SOURCES;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCoreConnectionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRepository;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.core.GenericTypeResolver;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;

/**
 * The connection row decides what may happen to a connection, never its history. So production code only writes
 * {@link ConnectionAudit}: its repository offers no read, no query text reads it, and nothing takes values from one. The
 * one reader is {@link IntegrationCoreConnectionPersonDataCatalog}, which gives the rows about a person to that person.
 * An admin page that shows the history to people would be the next one, and gets its exception here.
 */
class ConnectionHistoryArchTest extends HephaestusArchitectureTest {

    private static final String HISTORY = "(?:connection_audit|ConnectionAudit)";
    private static final Pattern MENTIONS_HISTORY = Pattern.compile("\\b" + HISTORY + "\\b", Pattern.CASE_INSENSITIVE);
    /** A text that has the history after a keyword that can read it. */
    private static final Pattern NAMES_HISTORY = Pattern.compile(
            "\\b(?i:from|join|into|update|using|table|only)\\s+(?:\"?\\w+\"?\\s*\\.\\s*)?\"?" + HISTORY + "\\b|,\\s*\"?"
                    + HISTORY + "\\s+\\w|\\bselect\\b.*\\b" + HISTORY + "\\b",
            Pattern.CASE_INSENSITIVE);
    /** A statement that only writes: it names the history once, as its target, and returns nothing of the row. */
    private static final Pattern WRITE = Pattern.compile(
            "(?:insert\\s+into|update|delete\\s+from)\\s+" + HISTORY + "\\b(?!.*(?:\\b" + HISTORY
                    + "\\b|\\breturning\\b)).*",
            Pattern.CASE_INSENSITIVE);

    @Test
    void shouldOnlyWriteTheHistoryInAQueryText() throws IOException {
        var texts = new ArrayList<String>();
        for (JavaClass type : classes) {
            type.getMethods().forEach(method -> texts.addAll(SourceSql.annotationSql(method, false)));
        }
        for (Path source : productionSources()) texts.addAll(textsOf(source));
        assertThat(texts.stream().filter(text -> NAMES_HISTORY.matcher(text).find()))
                .as("the statements of retention, account erasure and workspace removal")
                .hasSizeGreaterThanOrEqualTo(3);
        assertThat(texts).filteredOn(ConnectionHistoryArchTest::readsHistory).isEmpty();
    }

    @Test
    void shouldFindEachFormOfAQueryTextThatReadsTheHistory() {
        assertThat(List.of(
                        "SELECT 1 FROM connection_audit WHERE workspace_id = ?",
                        "select a from ConnectionAudit a",
                        "SELECT c.id FROM connection c, connection_audit a WHERE a.connection_id = c.id",
                        "UPDATE connection SET state = '' WHERE EXISTS (SELECT 1 FROM public.connection_audit)",
                        "UPDATE connection c SET state = '' FROM connection_audit a WHERE a.connection_id = c.id",
                        "DELETE FROM connection c USING \"connection_audit\" a WHERE a.connection_id = c.id",
                        "UPDATE connection_audit SET detail = NULL WHERE id = ? RETURNING to_state",
                        "DELETE FROM connection_audit WHERE id IN (SELECT id FROM connection_audit)"))
                .allMatch(ConnectionHistoryArchTest::readsHistory);
        assertThat(List.of(
                        "connection_audit",
                        "UPDATE connection_audit SET detail = NULL WHERE actor_account_id = ?",
                        "DELETE FROM ConnectionAudit a WHERE a.workspaceId = :workspaceId",
                        "INSERT INTO connection_audit(connection_id) VALUES (?)",
                        "SELECT * FROM connection_audited"))
                .noneMatch(ConnectionHistoryArchTest::readsHistory);
    }

    /** A query that is put together at run time takes the table from a text that is no query itself. */
    @Test
    void shouldNameTheTableOutsideAQueryOnlyForTheEntityExportAndErasure() throws IOException {
        var naming = new ArrayList<String>();
        for (Path source : productionSources()) {
            if (textsOf(source).stream().anyMatch(ConnectionHistoryArchTest::namesTheTableAlone)) {
                naming.add(source.getFileName().toString());
            }
        }
        assertThat(naming)
                .containsExactlyInAnyOrder(
                        // ErasureOrder names the store connection_audit without a query.
                        "ErasureOrder.java",
                        // The account adapter declares the columns that it clears with @ErasesColumns.
                        ConnectionAuditAccountErasureAdapter.class.getSimpleName() + ".java",
                        ConnectionAudit.class.getSimpleName() + ".java",
                        IntegrationCoreConnectionPersonDataCatalog.class.getSimpleName() + ".java");
        assertThat(List.of("connection_audit", "public.connection_audit", "connection_audit a WHERE a.id = ?"))
                .allMatch(ConnectionHistoryArchTest::namesTheTableAlone);
        assertThat(List.of("DELETE FROM connection_audit WHERE id = ?", "connection_audited"))
                .noneMatch(ConnectionHistoryArchTest::namesTheTableAlone);
    }

    private static boolean namesTheTableAlone(String text) {
        return MENTIONS_HISTORY.matcher(text).find()
                && !NAMES_HISTORY.matcher(text).find();
    }

    private static List<Path> productionSources() throws IOException {
        var sources = new ArrayList<Path>();
        for (Path root : PRODUCTION_SOURCES) {
            try (var paths = Files.walk(root)) {
                paths.filter(path -> path.toString().endsWith(".java")).forEach(sources::add);
            }
        }
        return sources;
    }

    private static List<String> textsOf(Path source) throws IOException {
        return SourceSql.statements(SourceSql.withoutQueryAnnotations(Files.readString(source)));
    }

    private static boolean readsHistory(String text) {
        return NAMES_HISTORY.matcher(text).find() && !WRITE.matcher(text).matches();
    }

    @Test
    void shouldOfferNoReadOfTheHistoryInARepository() {
        assertThat(repositoriesOfHistory(classes)).containsExactly(ConnectionAuditRepository.class);
        assertThat(readsOf(ConnectionAuditRepository.class)).isEmpty();
        assertThat(readsOf(ReadsHistory.class))
                .contains("findByConnectionId", "countByConnectionId", "states", "findAll", "existsById")
                .doesNotContain("save", "clear");
    }

    @Test
    void shouldTakeNoValueFromARowOfTheHistory() {
        assertThat(NO_ROW_READ.evaluate(classesWithTests).getFailureReport().getDetails().stream()
                        .filter(detail -> detail.contains(DecidesFromHistory.class.getName())))
                .as("a getter, a getter as a method reference, the class object of an entity manager's read,"
                        + " and an association")
                .hasSize(4);
        NO_ROW_READ.check(classes);
    }

    private static final ArchRule NO_ROW_READ = noClasses()
            .that()
            .doNotBelongToAnyOf(ConnectionAudit.class)
            .should(new ArchCondition<JavaClass>("read a row of the connection history") {
                @Override
                public void check(JavaClass type, ConditionEvents events) {
                    // noClasses() inverts the condition: each access that meets it is a violation.
                    type.getCodeUnitAccessesFromSelf().stream()
                            .filter(access -> access.getTargetOwner().isEquivalentTo(ConnectionAudit.class)
                                    && access.getName().matches("(?:get|is)[A-Z].*"))
                            .forEach(access ->
                                    events.add(SimpleConditionEvent.satisfied(type, access.getDescription())));
                    type.getReferencedClassObjects().stream()
                            .filter(object -> object.getRawType().isEquivalentTo(ConnectionAudit.class))
                            .forEach(object -> events.add(SimpleConditionEvent.satisfied(
                                    type, object.getOwner().getFullName() + " uses ConnectionAudit.class")));
                    type.getFields().stream()
                            .filter(field -> field.getAllInvolvedRawTypes().stream()
                                    .anyMatch(involved -> involved.isEquivalentTo(ConnectionAudit.class)))
                            .forEach(field -> events.add(
                                    SimpleConditionEvent.satisfied(type, field.getFullName() + " holds the history")));
                }
            })
            .because("the connection row decides what may happen to a connection, never its history");

    private static List<Class<?>> repositoriesOfHistory(Iterable<JavaClass> types) {
        var found = new ArrayList<Class<?>>();
        for (JavaClass type : types) {
            if (!type.isInterface() || !type.isAssignableTo(Repository.class)) continue;
            Class<?> repository = type.reflect();
            Class<?> @Nullable [] arguments = GenericTypeResolver.resolveTypeArguments(repository, Repository.class);
            if (arguments != null && arguments[0] == ConnectionAudit.class) found.add(repository);
        }
        return found;
    }

    /** The methods that are neither a save nor a change. */
    private static List<String> readsOf(Class<?> repository) {
        return Arrays.stream(repository.getMethods())
                .filter(method -> !method.isAnnotationPresent(Modifying.class))
                .map(Method::getName)
                .filter(name -> !name.startsWith("save"))
                .distinct()
                .toList();
    }

    @SuppressWarnings({"unused", "UnusedNestedClass", "UnusedMethod"}) // Read by reflection only.
    private interface ReadsHistory extends CrudRepository<ConnectionAudit, Long> {
        Optional<ConnectionAudit> findByConnectionId(long connectionId);

        long countByConnectionId(long connectionId);

        @Query("SELECT a.toState FROM ConnectionAudit a")
        List<String> states();

        @Modifying
        @Query("DELETE FROM ConnectionAudit a")
        void clear();
    }

    @SuppressWarnings({"unused", "UnusedNestedClass", "UnusedMethod"}) // Read by ArchUnit only.
    private static final class DecidesFromHistory {
        private List<ConnectionAudit> history = List.of();

        boolean ended(ConnectionAudit last) {
            return "DISCONNECT".equals(last.getEventType());
        }

        List<String> types(List<ConnectionAudit> rows) {
            return rows.stream().map(ConnectionAudit::getEventType).toList();
        }

        Object row(EntityManager entities) {
            return entities.find(ConnectionAudit.class, 1L);
        }
    }
}
