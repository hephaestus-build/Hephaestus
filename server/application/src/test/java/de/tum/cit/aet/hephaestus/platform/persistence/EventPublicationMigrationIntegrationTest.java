package de.tum.cit.aet.hephaestus.platform.persistence;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Instant;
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
import org.springframework.modulith.events.core.EventSerializer;
import org.springframework.transaction.event.TransactionalApplicationListenerMethodAdapter;
import org.springframework.util.ClassUtils;

class EventPublicationMigrationIntegrationTest extends BaseIntegrationTest {
    private static final String ALL = "1797584401000-1";
    private static final String TWELVE_OWNERS = "1797757201000-1";
    private static final String CONNECTIONS_FOLDERS = "1797930001000-1";
    private static final String CONNECTIONS_FINAL_NAMES = "1797973201000-1";
    private static final String WORKSPACE_RESUMED_EVENT = "1798511286000-1";
    private static final String INTEGRATIONS_FOLDERS = "1798657524000-1";
    private static final String MODULE_NAMES = "1798761540000-1";
    /** Every move after the upgrade floor, in the order in which a database runs them. A later move can rename a class again. */
    private static final List<String> MOVES = List.of(
            "all",
            "twelve-owners",
            "connections-folders",
            "connections-final-names",
            "reviewed-item",
            "workspace-resumed-event",
            "integrations-folders",
            "module-names");

    private static final Identity READBACK_LISTENER = Identity.of(
            "mentor.job" + ".FeedbackRepairWake.observed", "delivery.spi" + ".FeedbackReadbackObservedEvent");

    /** The last names of listeners that a later release removed. Their moves stay in the fixtures, their handlers do not. */
    private static final Set<String> REMOVED = Set.of(
            READBACK_LISTENER.listener(),
            Identity.of("mentoring.feedback.thread.FeedbackThreadResolver.admitted", "reviews.contract.ResultsAdmitted")
                    .listener(),
            Identity.of("mentoring.feedback.thread.FeedbackThreadResolver.marked", "reviews.spi.ResultMarkChanged")
                    .listener(),
            Identity.of("mentoring.feedback.CommandAnswers.on", "mentoring.feedback.CommentedReviewDecided")
                    .listener(),
            Identity.of("reviews.job.ReviewJobCompletionService.cancel", "reviews.spi.ReviewCancellationRequested")
                    .listener(),
            // No release had this listener or its event.
            Identity.of("workspaces.WorkspaceActivationService.onResumed", "workspaces.contract.WorkspaceResumedEvent")
                    .listener(),
            Identity.of(
                            "mentor.conversation.turn.ConversationTurnCompletion.settle",
                            "mentor.conversation.turn.ConversationReceiptsDue")
                    .listener(),
            Identity.of("mentor.job.CompositionInputsRelease.ended", "reviews.job.CompositionAttemptEnded")
                    .listener(),
            Identity.of(
                            "mentor.feedback.thread.FeedbackThreadResolver.recorded",
                            "reviews.result" + ".ProblemLineageRecorded")
                    .listener(),
            Identity.of("reviews.review.ItemEventReviewListener.on", "work.api" + ".ItemSourceObserved")
                    .listener(),
            Identity.of(
                            "mentoring.conversation.turn.ConversationTurnCompletion.billTakenBack",
                            "mentoring.conversation" + ".ConversationLedgerEvents$AttemptTakenBack")
                    .listener(),
            Identity.of(
                            "mentoring.conversation.ConversationSlackReplies.changed",
                            "mentoring.conversation" + ".ConversationLedgerEvents$EntryChanged")
                    .listener(),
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

    /** The earlier listener distinguished a decision on the work from the end of the review. */
    private static final Change COMMAND_ANSWER_LATER = new Change(
            Identity.of("reviews.review.ReviewCommandListener.on", "reviews.review.CommentedReviewWorkSettled"),
            COMMAND_ANSWER.after());

    private static final String UNMOVED = "de.tum.cit.aet.hephaestus.core.event.Unmoved";

    @Autowired
    private AbstractApplicationContext context;

    @Autowired
    private EventSerializer serializer;

    @Test
    void shouldRouteBothWaitingGapsToTheCurrentListenerAndReadAnEarlierEnd() throws Exception {
        String path = changelog("refactor-connection-events");
        var database = TestDatabaseCleanup.createMigratedDatabase("publication_connection_events");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        path,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var log = liquibase.getDatabaseChangeLog();
            var migration = log.getChangeSets().getFirst();
            jdbc.update("""
                    INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)
                    VALUES (7, 'gaps', 'ORG', 'Gaps', 'gaps', 'ACTIVE')
                    """);
            jdbc.update("""
                    INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, server_url, origin,
                        gitlab_group_id, config, lifecycle_generation, activated_at)
                    VALUES (11, 7, 'GITLAB', gen_random_uuid()::text, 'ACTIVE', 'https://gitlab.example.test',
                        'https://gitlab.example.test', 7, '{"mode":"GITLAB"}', 3, '2026-03-04 11:00:00+00')
                    """);
            var rows = new ArrayList<UUID>();
            var current = Identity.of(
                    "work.sync.api.ConnectionSync.on", "connections.connection.ConnectionAccessRestoredEvent");
            var ended = Identity.of(
                    "connections.connection.SharedTokenChecks.on",
                    "connections.connection.ConnectionLifecycleEvent$Deactivated");
            var credential = Identity.of(
                    "connections.connection.ConnectionUpkeep.onCredentialsReplaced",
                    "connections.connection.ConnectionCredentialsReplacedEvent");
            var old = List.of(
                    Identity.of(
                            "work.sync.api.WebhookGapSync.on",
                            "connections.connection.ConnectionWebhooksRestoredEvent"),
                    Identity.of(
                            "work.sync.api.WebhookGapSync.on", "connections.connection.ConnectionAccessRestoredEvent"),
                    Identity.of(
                            "work.sync.api.WebhookGapSync.on", "connections.connection.ConnectionAccessRestoredEvent"),
                    credential,
                    ended);
            for (var identity : old) {
                UUID id = UUID.randomUUID();
                rows.add(id);
                jdbc.update(
                        """
                        INSERT INTO event_publication (id, event_type, listener_id, serialized_event,
                            publication_date, status, completion_attempts)
                        VALUES (?, ?, ?, ?, ?::timestamptz, 'FAILED', 2)
                        """,
                        id,
                        identity.event(),
                        identity.listener(),
                        identity.equals(credential)
                                ? "{\"workspaceId\":7,\"connectionId\":11,\"kind\":\"GITLAB\",\"endedProblem\":\"CREDENTIAL_REFUSED\"}"
                                : "{\"workspaceId\":7,\"connectionId\":11,\"kind\":\"GITLAB\"}",
                        rows.size() == 3 ? "2026-03-04 10:00:00+00" : "2026-03-04 12:00:00+00");
            }
            connection.commit();
            migration.execute(log, liquibase.getDatabase());
            var handlers = registeredHandlers();
            for (UUID id : rows) {
                var identity = rows.indexOf(id) < 3 ? current : old.get(rows.indexOf(id));
                assertRegistered(identity, handlers);
                String payload = requireNonNull(
                        jdbc.queryForObject("""
                        SELECT serialized_event FROM event_publication
                        WHERE id = ? AND listener_id = ? AND event_type = ? AND status = 'FAILED' AND completion_attempts = 2
                        """, String.class, id, identity.listener(), identity.event()));
                if (identity.equals(ended)) {
                    var event = serializer.deserialize(payload, ConnectionLifecycleEvent.Deactivated.class);
                    assertThat(event.workspaceId()).isEqualTo(7);
                    assertThat(event.generation()).isEqualTo(-1);
                } else if (identity.equals(credential)) {
                    var event = serializer.deserialize(payload, ConnectionCredentialsReplacedEvent.class);
                    assertThat(event.replacedAt()).isEqualTo(Instant.parse("2026-03-04T12:00:00Z"));
                } else {
                    var event = serializer.deserialize(payload, ConnectionAccessRestoredEvent.class);
                    assertThat(event.connectionId()).isEqualTo(11);
                    boolean late = id.equals(rows.get(2));
                    assertThat(event.readAfter())
                            .isEqualTo(Instant.parse(late ? "2026-03-04T10:00:00Z" : "2026-03-04T12:00:00Z"));
                    assertThat(event.initial()).isFalse();
                    assertThat(event.generation()).isEqualTo(late ? -1 : 3);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ConversationSlackReplies.changed", "ConversationTurnCompletion.billTakenBack"})
    void shouldStopBeforeLosingAConversationEventOfThePreviousRelease(String listener) throws Exception {
        var database = TestDatabaseCleanup.createDatabase(
                "publication_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", "-move-all.xml");
        var jdbc = new JdbcTemplate(PracticeMigrationFixture.dataSource(database));
        var change = fixtures("all").stream()
                .filter(move -> method(move.before()).endsWith(listener))
                .findFirst()
                .orElseThrow();
        var pending = insert(jdbc, change, false);

        var owner = PostgreSQLTestContainer.asOwner(database);
        assertThatThrownBy(() -> PostgreSQLTestContainer.migrateDatabase(owner, "prod"))
                .hasStackTraceContaining("Some conversation events still wait for the previous release (1)");
        var moved = fixtures("module-names").stream()
                .filter(move -> method(move.before()).endsWith(listener))
                .findFirst()
                .orElseThrow();
        assertThat(pending.read(jdbc)).isEqualTo(moved.before());
        String runtime = "SELECT id FROM databasechangelog WHERE filename LIKE '%-feat-runtime.xml'";
        assertThat(jdbc.queryForList(runtime, String.class)).isEmpty();

        // The previous release finished the event in the restored database.
        jdbc.update("DELETE FROM event_publication WHERE id = ?", pending.id());
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        assertThat(jdbc.queryForList(runtime, String.class)).contains("1798604671463-0");
    }

    @Test
    void shouldKeepOnlyPendingEventsWithLiveListenersAcrossTheRuntimeUpgrade() throws Exception {
        var database = TestDatabaseCleanup.createDatabase("publication_before_runtime");
        PracticeMigrationFixture.upgradeBefore(database, "prod", "-feat-runtime.xml");
        var jdbc = new JdbcTemplate(PracticeMigrationFixture.dataSource(database));
        var waiting = new ArrayList<Row>();
        for (var change : fixtures("module-names")) {
            // The previous release must finish both conversation events before the upgrade.
            boolean finished = method(change.before()).startsWith("de.tum.cit.aet.hephaestus.mentor.conversation.");
            var row = insert(jdbc, change, finished);
            if (!finished) waiting.add(row);
        }
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");

        var handlers = registeredHandlers();
        int registered = 0;
        for (var row : waiting) {
            var target = row.change().after();
            if (REMOVED.contains(target.listener())) {
                // The runtime migration retires the command answers and feedback threads of the old review engine.
                assertThat(jdbc.queryForList("SELECT id FROM event_publication WHERE id = ?", UUID.class, row.id()))
                        .isEmpty();
            } else {
                assertThat(row.read(jdbc)).isEqualTo(target);
                assertRegistered(target, handlers);
                registered++;
            }
        }
        assertThat(waiting).hasSize(15);
        assertThat(registered).isEqualTo(12);
    }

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
    void shouldResolveBothListenersWhenTheWorkspaceResumedEventMoves() throws Exception {
        verifyMove("workspace-resumed-event", WORKSPACE_RESUMED_EVENT, 2, 1, "moved", UnaryOperator.identity());
    }

    @Test
    void shouldResolveEveryPublicationWhenEachModuleGetsItsIntegrationsFolder() throws Exception {
        verifyMove("integrations-folders", INTEGRATIONS_FOLDERS, 14, 7, "moved", UnaryOperator.identity());
    }

    @Test
    void shouldResolveEveryPublicationWhenTheModulesGetTheirNames() throws Exception {
        verifyMove("module-names", MODULE_NAMES, 17, 14, "moved", UnaryOperator.identity());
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
    void shouldDeliverAWaitingReviewToTheNewListener() throws Exception {
        var moves = fixtures("reviewed-item");
        assertThat(moves).hasSize(1);
        verifyListener(
                "refactor-reviewed-item-listener",
                "1798508493089-1",
                "publication_reviewed_item",
                moves.getFirst(),
                ACTIVATION_LISTENER.after());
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
    void shouldMoveAWaitingAnswerToACommentToTheMentor(boolean later) throws Exception {
        var database = TestDatabaseCleanup.createDatabase(
                later ? "publication_command_answer_later" : "publication_command_answer");
        PracticeMigrationFixture.upgradeBefore(database, "prod", "-refactor-one-inbox-for-questions.xml");
        verifyListener(
                "refactor-command-answer-listener",
                "1798118100000-1",
                database,
                later ? COMMAND_ANSWER_LATER : COMMAND_ANSWER,
                Identity.of("reviews.review.ReviewCommandListener.on", "reviews.events.BotCommandReceivedEvent"));
    }

    @Test
    void shouldRemoveOnlyTheWaitingDeliveriesOfTheReadbackListener() throws Exception {
        String path = changelog("refactor-remove-feedback-readback-listener");
        var database = TestDatabaseCleanup.createMigratedDatabase("publication_readback_listener");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        path,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var log = liquibase.getDatabaseChangeLog();
            insert(jdbc, new Change(READBACK_LISTENER, READBACK_LISTENER), false);
            var other = CREDENTIAL_LISTENER.after();
            insert(jdbc, new Change(other, other), false);
            connection.commit();

            log.getChangeSets().getFirst().execute(log, liquibase.getDatabase());

            assertThat(jdbc.queryForList("SELECT listener_id FROM event_publication", String.class))
                    .containsExactly(other.listener());
        }
    }

    private void verifyListener(String file, String id, String databaseName, Change change, Identity other)
            throws Exception {
        verifyListener(file, id, TestDatabaseCleanup.createMigratedDatabase(databaseName), change, other);
    }

    private void verifyListener(String file, String id, TestDatabase database, Change change, Identity other)
            throws Exception {
        String path = changelog(file);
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
            assertCurrent(today(waiting.read(jdbc), "integrations-folders"), registeredHandlers());
            assertThat(untouched.read(jdbc)).isEqualTo(other);

            if (change.after().equals(COMMAND_ANSWER.after())) {
                assertThatThrownBy(() -> migration.rollback(liquibase.getDatabase()))
                        .hasStackTraceContaining("Restore the backup from before the review command listener changed");
                return;
            }
            migration.rollback(liquibase.getDatabase());

            assertThat(waiting.read(jdbc)).isEqualTo(change.before());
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
                    assertCurrent(current, handlers);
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
            if (moved.before().equals(current)) return today(moved.after(), "integrations-folders");
        }
        return current;
    }

    private void assertCurrent(Identity stored, Map<String, Method> handlers) {
        if (REMOVED.contains(stored.listener())) assertThat(handlers).doesNotContainKey(stored.listener());
        else assertRegistered(stored, handlers);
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
