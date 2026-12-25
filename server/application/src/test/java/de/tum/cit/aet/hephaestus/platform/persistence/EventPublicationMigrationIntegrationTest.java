package de.tum.cit.aet.hephaestus.platform.persistence;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import liquibase.Liquibase;
import liquibase.change.core.RawSQLChange;
import liquibase.changelog.ChangeSet;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.support.AbstractApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.modulith.events.core.EventListenerMethodMetadata;
import org.springframework.transaction.event.TransactionalApplicationListenerMethodAdapter;
import org.springframework.util.ClassUtils;

class EventPublicationMigrationIntegrationTest extends BaseIntegrationTest {
    private static final String ALL = "1797584401000-1";
    private static final String TWELVE_OWNERS = "1797757201000-1";
    private static final String CONNECTIONS_FOLDERS = "1797930001000-1";
    private static final String CONNECTIONS_FINAL_NAMES = "1797973201000-1";
    /** Every move after the upgrade floor, in the order in which a database runs them. A later move can rename a class again. */
    private static final List<String> MOVES =
            List.of("all", "twelve-owners", "connections-folders", "connections-final-names");

    /** The last names of listeners that a later release removed. Their moves stay in the fixtures, their handlers do not. */
    private static final Set<String> REMOVED = Set.of(
            "de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabConnectionStateListener.onDeactivated("
                    + "de.tum.cit.aet.hephaestus.connections.api" + ".ConnectionLifecycleEvent$Deactivated)",
            "de.tum.cit.aet.hephaestus.work.activity" + ".ActivityFactDelivery.on("
                    + "de.tum.cit.aet.hephaestus.work.activity" + ".ActivityFact)");

    /** Listener methods that went to another class. They are in no fixture and have a test of their own. */
    private static final Change CREDENTIAL_LISTENER = new Change(
            Identity.of(
                    "connections.cleanup.ProviderResourceCleanupDispatcher.on",
                    "connections.connection.ConnectionCredentialsReplacedEvent"),
            Identity.of(
                    "connections.connection.ConnectionProviderResourceCleanup.on",
                    "connections.connection.ConnectionCredentialsReplacedEvent"));

    private static final Change ACTIVATION_LISTENER = new Change(
            Identity.of(
                    "connections.provider.github.installation.GitHubInstallationRecheck.onActivated",
                    "connections.connection.ConnectionLifecycleEvent$Activated"),
            Identity.of(
                    "connections.connection.ActivationChecks.on",
                    "connections.connection.ConnectionLifecycleEvent$Activated"));

    private static final Change COMMAND_ANSWER = new Change(
            Identity.of("reviews.review.ReviewCommandListener.on", "reviews.review.CommentRequestedReviewEnded"),
            Identity.of("mentor.feedback.CommandAnswers.on", "mentor.feedback.CommentedReviewDecided"));

    /** The second event that asked for this answer. A rollback cannot tell it from the first, which asks for the same. */
    private static final Change COMMAND_ANSWER_LATER = new Change(
            Identity.of("reviews.review.ReviewCommandListener.on", "reviews.review.CommentedReviewWorkSettled"),
            COMMAND_ANSWER.after());

    private static final String UNMOVED = "de.tum.cit.aet.hephaestus.core.event.Unmoved";

    @Autowired
    private AbstractApplicationContext context;

    @Test
    void shouldResolveEveryPublicationWhenTheRemainingOwnersMove() throws Exception {
        verifyMove("all", ALL, 24, 22, "moved", UnaryOperator.identity());
    }

    @Test
    void shouldResolveEveryPublicationWhenTheTwelveOwnersArrive() throws Exception {
        verifyMove("twelve-owners", TWELVE_OWNERS, 23, 21, "moved", UnaryOperator.identity());
    }

    @Test
    void shouldResolveEveryPublicationWhenTheFoldersOfConnectionsMove() throws Exception {
        verifyMove("connections-folders", CONNECTIONS_FOLDERS, 3, 3, "moved", UnaryOperator.identity());
    }

    @Test
    void shouldResolveEveryPublicationWhenTheClassesOfConnectionsGetTheirFinalNames() throws Exception {
        verifyMove("connections-final-names", CONNECTIONS_FINAL_NAMES, 4, 4, "moved", UnaryOperator.identity());
    }

    @Test
    void shouldDeliverAWaitingCredentialEventToItsNewListener() throws Exception {
        verifyListener(
                "refactor-removal-connection-id",
                "1797980400000-2",
                "publication_credential_listener",
                CREDENTIAL_LISTENER,
                Identity.of(
                        "connections.cleanup.ProviderResourceCleanupDispatcher.on",
                        "connections.cleanup.ProviderResourceCleanupRequested"));
    }

    @Test
    void shouldDeliverAWaitingActivationToItsNewListener() throws Exception {
        verifyListener(
                "refactor-activation-listener",
                "1797991200000-1",
                "publication_activation_listener",
                ACTIVATION_LISTENER,
                CREDENTIAL_LISTENER.after());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldDeliverAWaitingAnswerToACommentToTheMentor(boolean later) throws Exception {
        verifyListener(
                "refactor-command-answer-listener",
                "1798118100000-1",
                later ? "publication_command_answer_later" : "publication_command_answer",
                later ? COMMAND_ANSWER_LATER : COMMAND_ANSWER,
                Identity.of("reviews.review.ReviewCommandListener.on", "reviews.events.BotCommandReceivedEvent"),
                COMMAND_ANSWER.before());
    }

    private void verifyListener(String file, String id, String databaseName, Change change, Identity other)
            throws Exception {
        verifyListener(file, id, databaseName, change, other, change.before());
    }

    private void verifyListener(
            String file, String id, String databaseName, Change change, Identity other, Identity rolledBack)
            throws Exception {
        String path = changelog(file);
        var database = TestDatabaseCleanup.createMigratedDatabase(databaseName);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        path,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var log = liquibase.getDatabaseChangeLog();
            var migration = requireNonNull(log.getChangeSet(path, "hephaestus", id));
            var waiting = insert(jdbc, change, false);
            var untouched = insert(jdbc, new Change(other, other), false);
            connection.commit();

            migration.execute(log, liquibase.getDatabase());

            assertThat(waiting.read(jdbc)).isEqualTo(change.after());
            assertRegistered(waiting.read(jdbc), registeredHandlers());
            assertThat(untouched.read(jdbc)).isEqualTo(other);

            migration.rollback(liquibase.getDatabase());

            assertThat(waiting.read(jdbc)).isEqualTo(rolledBack);
            assertThat(untouched.read(jdbc)).isEqualTo(other);
        }
    }

    // These two tests run the same checks on a broken change set. They show that the checks can fail.
    @Test
    void shouldRejectAMigrationThatChangesNothing() {
        assertThatThrownBy(
                        () -> verifyMove("connections-folders", CONNECTIONS_FOLDERS, 3, 3, "noop", sql -> "SELECT 1"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("connections.repair.ProviderResourceRepairDispatcher.on(");
    }

    @Test
    void shouldRejectAMigrationThatOmitsOneMovedClass() {
        assertThatThrownBy(() -> verifyMove(
                        "connections-folders",
                        CONNECTIONS_FOLDERS,
                        3,
                        3,
                        "omitted",
                        sql -> omit(sql, "connections.connection.repair.ProviderResourceRepairDispatcher")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("connections.repair.ProviderResourceRepairDispatcher.on(");
    }

    private static String omit(String sql, String type) {
        String mapping = "('de.tum.cit.aet.hephaestus." + type + "',";
        String kept = sql.lines().filter(line -> !line.contains(mapping)).collect(Collectors.joining("\n"));
        assertThat(kept.lines()).hasSize((int) sql.lines().count() - 1);
        return kept;
    }

    private void verifyMove(
            String move, String id, int listeners, int events, String variant, UnaryOperator<String> mutation)
            throws Exception {
        var changes = fixtures(move);
        assertThat(changes).hasSize(listeners);
        assertThat(changes).extracting(change -> change.before().listener()).doesNotHaveDuplicates();
        assertThat(changes).extracting(change -> change.after().listener()).doesNotHaveDuplicates();
        var eventNames = new HashSet<String>();
        var movedEvents = changes.stream()
                .filter(change -> !change.before().event().equals(change.after().event()))
                .filter(change -> eventNames.add(change.before().event()))
                .toList();
        assertThat(movedEvents).hasSize(events);

        var handlers = registeredHandlers();
        String path = changelog("move-" + move);
        String databaseName = "publication_" + move.replace('-', '_') + "_" + variant;
        var database = TestDatabaseCleanup.createMigratedDatabase(databaseName);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        path,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var log = liquibase.getDatabaseChangeLog();
            assertThat(log.getChangeSets()).hasSize(1);
            var migration = log.getChangeSets().getFirst();
            assertThat(migration.getId()).isEqualTo(id);
            assertThat(migration.getAuthor()).isEqualTo("hephaestus");
            assertThat(jdbc.queryForList(
                            "SELECT filename FROM databasechangelog WHERE id = ? AND author = 'hephaestus'",
                            String.class,
                            id))
                    .containsExactly(path);

            var rows = new ArrayList<Row>();
            for (var change : changes) {
                rows.add(insert(jdbc, change, false));
                rows.add(insert(jdbc, change, true));
            }
            var controls = boundaryCases(movedEvents.getFirst()).stream()
                    .map(change -> insert(jdbc, change, false))
                    .toList();
            var seeded = new ArrayList<>(rows);
            seeded.addAll(controls);
            // Liquibase turned off autocommit, and ChangeSet.execute rolls back the open transaction
            // after its precondition checks. Commit the seeded rows so that the change set sees them.
            connection.commit();
            try (var reader =
                    DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
                var committed = new JdbcTemplate(new SingleConnectionDataSource(reader, true));
                for (var row : seeded) {
                    assertThat(row.read(committed)).isEqualTo(row.change().before());
                }
            }
            var sql = (RawSQLChange) migration.getChanges().getFirst();
            sql.setSql(mutation.apply(sql.getSql()));
            // Liquibase already recorded the migration. Direct execution replays just this change set.
            for (int pass = 0; pass < 2; pass++) {
                assertThat(migration.execute(log, liquibase.getDatabase())).isEqualTo(ChangeSet.ExecType.EXECUTED);
                for (var row : rows) {
                    var stored = row.read(jdbc);
                    assertThat(stored).isEqualTo(row.change().after());
                    var current = today(stored, move);
                    if (REMOVED.contains(current.listener())) {
                        assertThat(handlers).doesNotContainKey(current.listener());
                    } else {
                        assertRegistered(current, handlers);
                    }
                }
                for (var row : controls) {
                    assertThat(row.read(jdbc)).isEqualTo(row.change().after());
                }
            }
            migration.rollback(liquibase.getDatabase());
            for (var row : seeded) {
                assertThat(row.read(jdbc)).isEqualTo(row.change().before());
            }
        }
    }

    private static String changelog(String slug) throws IOException {
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-" + slug + ".xml");
        assertThat(files).hasSize(1);
        String filename = requireNonNull(files[0].getFilename());
        assertThat(filename).matches("[0-9]{14}-" + slug + "\\.xml");
        return "db/changelog/next/" + filename;
    }

    private Map<String, Method> registeredHandlers() {
        var environment = context.getEnvironment();
        assertThat(environment.getRequiredProperty("spring.modulith.events.registry-trigger-annotation"))
                .isEqualTo(ApplicationModuleListener.class.getName());
        var registry = EventListenerMethodMetadata.of(() -> environment);
        return context.getApplicationListeners().stream()
                .filter(TransactionalApplicationListenerMethodAdapter.class::isInstance)
                .map(TransactionalApplicationListenerMethodAdapter.class::cast)
                .filter(listener -> registry.triggersRegistry(listener.getTargetMethod()))
                .collect(Collectors.toMap(
                        TransactionalApplicationListenerMethodAdapter::getListenerId,
                        TransactionalApplicationListenerMethodAdapter::getTargetMethod));
    }

    /** The names that {@code stored} has after the moves that follow {@code move}. */
    private static Identity today(Identity stored, String move) throws IOException {
        var current = stored;
        for (String later : MOVES.subList(MOVES.indexOf(move) + 1, MOVES.size())) {
            for (var change : fixtures(later)) {
                if (change.before().equals(current)) {
                    current = change.after();
                    break;
                }
            }
        }
        for (var moved : List.of(CREDENTIAL_LISTENER, ACTIVATION_LISTENER, COMMAND_ANSWER)) {
            if (moved.before().equals(current)) return moved.after();
        }
        return current;
    }

    private void assertRegistered(Identity stored, Map<String, Method> handlers) {
        var event = ClassUtils.resolveClassName(stored.event(), context.getClassLoader());
        assertThat(event.getName()).isEqualTo(stored.event());
        var method = requireNonNull(handlers.get(stored.listener()), stored.listener());
        assertThat(method.getParameterTypes()).containsExactly(event);
        assertThat(stored.listener()).isEqualTo(ClassUtils.getQualifiedMethodName(method) + "(" + stored.event() + ")");
    }

    private record Identity(String event, String listener) {
        static Identity of(String method, String type) {
            String root = "de.tum.cit.aet.hephaestus.";
            String event = root + type;
            return new Identity(event, root + method + "(" + event + ")");
        }
    }

    private record Change(Identity before, Identity after) {}

    // Relative binary names keep historical signatures outside the package rewrite.
    // Each line gives the method and event before the move, then the method and event after it.
    private static List<Change> fixtures(String move) throws IOException {
        return new ClassPathResource("db/publication-moves/" + move + ".txt")
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .map(line -> {
                    var names = line.split(" ");
                    assertThat(names).as(line).hasSize(4);
                    return new Change(Identity.of(names[0], names[1]), Identity.of(names[2], names[3]));
                })
                .toList();
    }

    private static List<Change> boundaryCases(Change change) {
        String old = change.before().event();
        String moved = change.after().event();
        var untouched = new Identity(
                old + "$Other", "x" + old + ".on(" + old + "Extra," + old + "$Other," + old + "-tag,:" + old + ")");
        return List.of(
                new Change(untouched, untouched),
                new Change(
                        new Identity("prefix." + old, old + ".on(" + old + "," + old + ")"),
                        new Identity("prefix." + old, moved + ".on(" + moved + "," + moved + ")")),
                new Change(new Identity(old, "stable"), new Identity(moved, "stable")),
                new Change(new Identity(old + "Extra", old), new Identity(old + "Extra", moved)),
                // An unmoved name between two moved ones must stay whole, and the rollback must restore the mixed ID.
                // PublicationMoveChangelogTest owns the order of the parts.
                new Change(
                        new Identity(old, method(change.before()) + "(" + UNMOVED + "," + old + ")"),
                        new Identity(moved, method(change.after()) + "(" + UNMOVED + "," + moved + ")")));
    }

    private static String method(Identity identity) {
        return identity.listener().substring(0, identity.listener().indexOf('('));
    }

    private record Row(UUID id, Change change, boolean completed) {
        Identity read(JdbcTemplate jdbc) {
            return requireNonNull(jdbc.queryForObject(
                    """
                    SELECT event_type, listener_id FROM event_publication
                    WHERE id = ? AND (completion_date IS NOT NULL) = ? AND status = ?
                      AND serialized_event = ? AND completion_attempts = 2
                    """,
                    (rs, index) -> new Identity(requireNonNull(rs.getString(1)), requireNonNull(rs.getString(2))),
                    id,
                    completed,
                    completed ? "COMPLETED" : "FAILED",
                    payload(change)));
        }
    }

    private static String payload(Change change) {
        return "{\"type\":\"" + change.before().event() + "\"}";
    }

    private static Row insert(JdbcTemplate jdbc, Change change, boolean completed) {
        var row = new Row(UUID.randomUUID(), change, completed);
        jdbc.update(
                """
                INSERT INTO event_publication
                    (id, event_type, listener_id, serialized_event, publication_date, completion_date, status, completion_attempts)
                VALUES (?, ?, ?, ?, now(), CASE WHEN ? THEN now() END, ?, 2)
                """,
                row.id(),
                change.before().event(),
                change.before().listener(),
                payload(change),
                completed,
                completed ? "COMPLETED" : "FAILED");
        return row;
    }
}
