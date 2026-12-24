package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.mentor.feedback.ShownConversationAnswers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Compares what an integration declares about its disconnect with what a real disconnect does to the tables. The test
 * of each integration seeds a row of every kind of data that the integration can cause, and names the tables of each
 * declared category.
 *
 * <p>It sees a table only when the disconnect takes a row from it: a new erasure needs a seeded row in that test.
 */
@TestComponent
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DisconnectErasureCheck {

    private static final String OTHER_WORK = "a-result-about-other-work-stays";

    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final OwnerScope owners;
    private final PracticeModelTestFixtures practices;
    private final ConnectionLifecycle connections;
    private final ConnectionErasures erasures;

    @PersistenceContext
    private @Nullable EntityManager entities;

    /**
     * Stands in each seeded text that the disconnect of this workspace must erase, also where the row around it stays.
     * A search for the words of one workspace finds no text of another one.
     */
    public static String words(long workspaceId) {
        return "words-that-the-disconnect-of-" + workspaceId + "-erases";
    }

    /** The tables of the categories that every integration declares: what a review wrote from its data. */
    public static Map<Erased, Set<String>> derivedTables() {
        var tables = new EnumMap<Erased, Set<String>>(Erased.class);
        tables.put(
                Erased.PRACTICE_RESULTS,
                Set.of(
                        "result",
                        "problem",
                        "problem_lineage",
                        "result_mark",
                        "team_result",
                        "review_item",
                        "review_item_copied_identity"));
        tables.put(
                Erased.FEEDBACK,
                Set.of(
                        "feedback",
                        "feedback_basis",
                        "feedback_copy",
                        "feedback_copied_identity",
                        "feedback_decision",
                        "feedback_response",
                        "feedback_thread_resolution",
                        "card_command",
                        "practice_advice_revision",
                        "practice_advice_source",
                        "team_advice_source"));
        tables.put(Erased.ANSWERS, Set.of("conversation_entry"));
        return tables;
    }

    /** Counts the seeded rows of this workspace in the categories that every integration keeps. */
    public static Map<Kept, String> keptEverywhere(long workspaceId) {
        var counts = new EnumMap<Kept, String>(Kept.class);
        counts.put(
                Kept.WORKSPACE,
                "SELECT count(*) FROM membership m JOIN practice p ON p.workspace_id = m.workspace_id"
                        + " WHERE m.workspace_id = " + workspaceId);
        counts.put(
                Kept.CONVERSATIONS,
                "SELECT count(*) FROM conversation_entry WHERE kind = 'USER' AND surface = 'APP' AND redacted_at IS NULL"
                        + " AND workspace_id = " + workspaceId);
        counts.put(Kept.REVIEW_RECORDS, "SELECT count(*) FROM review WHERE workspace_id = " + workspaceId);
        counts.put(Kept.CONNECTION_HISTORY, "SELECT count(*) FROM sync_job WHERE workspace_id = " + workspaceId);
        return counts;
    }

    /**
     * Disconnects, compares, and rolls back, so that no removal is sent to the provider.
     *
     * @param tables the tables of each category that the integration must declare as erased
     * @param kept a count of the rows of each category that it must declare as kept
     */
    public void verify(
            Connection connection,
            ConnectionStrategy strategy,
            boolean appInstallation,
            long admin,
            Map<Erased, Set<String>> tables,
            Map<Kept, String> kept) {
        var declared = erasures.effects(connection.getKind(), strategy.stepsAfterDisconnect(appInstallation));
        assertThat(declared.erased()).containsExactlyInAnyOrderElementsOf(tables.keySet());
        // The provider keeps its content: Hephaestus has no row that could show it.
        assertThat(declared.kept()).contains(Kept.PROVIDER_CONTENT);
        assertThat(declared.kept())
                .filteredOn(category -> category != Kept.PROVIDER_CONTENT)
                .containsExactlyInAnyOrderElementsOf(kept.keySet());

        var keptBefore = counts(kept);
        assertThat(keptBefore)
                .allSatisfy((category, rows) ->
                        assertThat(rows).as("seeded rows of %s", category).isPositive());
        String words = words(connection.getWorkspaceId());
        var withWords = tablesWith(words);

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            var deletedBefore = deletedRows();
            ConnectionFixtures.disconnect(
                    connections,
                    erasures,
                    connection,
                    Cause.byAccount(
                            "DISCONNECT", "ADMIN", admin, UUID.randomUUID().toString(), null),
                    strategy);
            Objects.requireNonNull(entities).flush();
            jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE");

            assertThat(tablesWith(words))
                    .as("tables that still have a text that must go")
                    .isEmpty();
            assertThat(counts(kept)).as("rows that must stay").isEqualTo(keptBefore);

            var lost = new HashSet<>(withWords);
            deletedRows().forEach((table, rows) -> {
                if (rows > deletedBefore.getOrDefault(table, 0L)) lost.add(table);
            });
            var named = tables.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
            assertThat(named)
                    .as("a table that lost data belongs to a declared category")
                    .containsAll(lost);
            assertThat(withDependents(lost))
                    .as("the disconnect erases every table of a declared category")
                    .containsAll(named);
            assertThat(tables)
                    .allSatisfy((category, own) ->
                            assertThat(own).as("seeded data of %s", category).containsAnyElementsOf(lost));
        });
    }

    /**
     * A review of the item with a result, delivered feedback, practice advice, and an answer in Hephaestus that showed
     * the feedback. The person also asked a question that has nothing to do with them.
     *
     * @return the person's conversation
     */
    public UUID seedReview(Workspace workspace, long person, String itemKind, long sourceId) {
        String words = words(workspace.getId());
        var work = practices.work(workspace, "disconnected-practice", itemKind, sourceId);
        var result = practices.resultWithProblem(work, person, words, words);
        var piece = practices.feedback(result, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, words);
        seedAdvice(result, person);
        UUID conversation = new ShownConversationAnswers(jdbc, transactions, owners)
                .show(piece, words)
                .conversation();
        seedQuestion(conversation, null, "How do I start a review?");
        return conversation;
    }

    /**
     * A review of an item of another tool, with its feedback.
     *
     * @return the count of its results and its feedback, which a disconnect of another tool keeps
     */
    public String seedOtherReview(Workspace workspace, long person, String itemKind) {
        var work = practices.work(workspace, "other-practice", itemKind, Unique.id());
        var result = practices.resultWithProblem(work, person, OTHER_WORK, OTHER_WORK);
        practices.feedback(result, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, OTHER_WORK);
        return """
                SELECT (SELECT count(*) FROM result whole_row
                        WHERE workspace_id = %1$d AND whole_row::text LIKE '%%%2$s%%')
                     * (SELECT count(*) FROM feedback whole_row
                        WHERE workspace_id = %1$d AND whole_row::text LIKE '%%%2$s%%')
                """.formatted(workspace.getId(), OTHER_WORK);
    }

    /** A message of the person, written in Slack when it has a Slack timestamp and in the app when it has none. */
    public void seedQuestion(UUID conversation, @Nullable String slackTs, String text) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO conversation_entry (id, workspace_id, conversation_id, account_id, seq, kind, surface, text,
                                                slack_ts, payload, created_at)
                SELECT ?, c.workspace_id, c.id, c.account_id,
                       (SELECT COALESCE(max(e.seq), 0) + 1 FROM conversation_entry e WHERE e.conversation_id = c.id),
                       'USER', ?, ?, ?,
                       jsonb_build_object('type', 'message', 'id', 'pi-' || ?, 'message',
                           jsonb_build_object('role', 'user',
                               'content', jsonb_build_array(jsonb_build_object('type', 'text', 'text', ?::text)))),
                       now()
                FROM conversation c WHERE c.id = ?
                """, id, slackTs == null ? "APP" : "SLACK", text, slackTs, id.toString(), text, conversation);
    }

    /** An ended sync of the connection. */
    public void seedSync(long workspaceId, long connectionId, IntegrationKind kind) {
        insert(
                "sync_job",
                Map.of(
                        "id",
                        Unique.id(),
                        "workspace_id",
                        workspaceId,
                        "connection_id",
                        connectionId,
                        "kind",
                        kind.name(),
                        "type",
                        "INITIAL",
                        "trigger_source",
                        "MANUAL",
                        "status",
                        "SUCCEEDED"));
    }

    /** Inserts as the table owner: the application role cannot write every table directly. */
    public static void insert(String table, Map<String, ?> values) {
        new SchemaRowSeeder(PostgreSQLTestContainer.ownerJdbc()).insert(table, values);
    }

    private static void seedAdvice(Result result, long person) {
        long workspaceId = result.getWorkspaceId();
        UUID advice = UUID.randomUUID();
        UUID revision = UUID.randomUUID();
        insert(
                "practice_advice",
                Map.of(
                        "id",
                        advice,
                        "workspace_id",
                        workspaceId,
                        "person_account_id",
                        person,
                        "practice_id",
                        result.getPracticeId(),
                        "state",
                        "CURRENT",
                        "version",
                        1L,
                        "latest_revision",
                        1));
        insert(
                "practice_advice_revision",
                Map.of(
                        "id",
                        revision,
                        "workspace_id",
                        workspaceId,
                        "person_account_id",
                        person,
                        "advice_id",
                        advice,
                        "number",
                        1,
                        "text",
                        words(workspaceId),
                        "review_id",
                        result.getReviewId(),
                        "cited_count",
                        1,
                        "source_count",
                        1));
        insert(
                "practice_advice_source",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "person_account_id",
                        person,
                        "revision_id",
                        revision,
                        "result_id",
                        result.getId(),
                        "cited",
                        true,
                        "ordinal",
                        0));
    }

    private Map<Kept, Long> counts(Map<Kept, String> queries) {
        var counts = new EnumMap<Kept, Long>(Kept.class);
        queries.forEach(
                (category, sql) -> counts.put(category, Objects.requireNonNull(jdbc.queryForObject(sql, Long.class))));
        return counts;
    }

    /** What this session deleted, cascades and the rows that row-level security hides included. */
    private Map<String, Long> deletedRows() {
        var deleted = new HashMap<String, Long>();
        jdbc.query("""
                SELECT COALESCE(pg_partition_root(relid), relid::regclass)::text AS name, sum(n_tup_del) AS deleted
                FROM pg_stat_xact_user_tables WHERE schemaname = 'public' GROUP BY 1
                """, row -> {
            deleted.put(row.getString("name"), row.getLong("deleted"));
        });
        return deleted;
    }

    private Set<String> tablesWith(String words) {
        String everyTable = jdbc.queryForList("""
                        SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                        WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND NOT c.relispartition
                          AND has_table_privilege(c.oid, 'SELECT')
                        """, String.class).stream()
                .map(table -> """
                        SELECT '%1$s' AS name WHERE EXISTS (
                            SELECT 1 FROM public."%1$s" whole_row WHERE whole_row::text LIKE '%%%2$s%%')
                        """.formatted(table, words))
                .collect(Collectors.joining(" UNION ALL "));
        return new HashSet<>(jdbc.queryForList(everyTable, String.class));
    }

    /** These tables and each table whose rows cannot outlive theirs: its foreign key keeps no row without the parent. */
    private Set<String> withDependents(Set<String> tables) {
        return new HashSet<>(jdbc.queryForList("""
                WITH RECURSIVE gone(id) AS (
                    SELECT c.oid FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE n.nspname = 'public' AND c.relname = ANY(string_to_array(?, ','))
                    UNION
                    SELECT f.conrelid FROM pg_constraint f JOIN gone ON f.confrelid = gone.id
                    WHERE f.contype = 'f' AND f.confdeltype NOT IN ('n', 'd'))
                SELECT c.relname FROM pg_class c JOIN gone ON gone.id = c.oid
                """, String.class, String.join(",", tables)));
    }
}
