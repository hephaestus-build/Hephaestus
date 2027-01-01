package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.mentoring.feedback.ChatReceipts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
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

    /** Stands in each seeded text that the disconnect must erase, also where the row around it stays. */
    public static final String WORDS = "words-that-the-disconnect-erases";

    /** The agent runtime holds these in its sessions, not in a table: {@code ToolDisconnectsTest} covers them. */
    private static final Set<Erased> SESSION_DATA = Set.of(Erased.ANSWERS);

    private static final String OTHER_WORK = "a-result-about-other-work-stays";

    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final PracticeModelTestFixtures practices;
    private final ConnectionLifecycle connections;
    private final ConnectionErasures erasures;

    @PersistenceContext
    private @Nullable EntityManager entities;

    /** The tables of the categories that every integration declares: what a review wrote from its data. */
    public static Map<Erased, Set<String>> derivedTables() {
        var tables = new EnumMap<Erased, Set<String>>(Erased.class);
        tables.put(
                Erased.PRACTICE_CHECKS,
                Set.of(
                        "review_check",
                        "problem",
                        "finding",
                        "evidence",
                        "check_mark",
                        "review_item",
                        "review_item_copied_identity"));
        tables.put(
                Erased.FEEDBACK,
                Set.of(
                        "feedback",
                        "text_source",
                        "feedback_copy",
                        "feedback_decision",
                        "feedback_response",
                        "feedback_thread_resolution",
                        "thread_message",
                        "card_command"));
        return tables;
    }

    /** Counts the seeded rows of the categories that every integration keeps. */
    public static Map<Kept, String> keptEverywhere() {
        var counts = new EnumMap<Kept, String>(Kept.class);
        counts.put(
                Kept.WORKSPACE, "SELECT count(*) FROM membership m JOIN practice p ON p.workspace_id = m.workspace_id");
        counts.put(Kept.REVIEW_RECORDS, "SELECT count(*) FROM review");
        counts.put(Kept.CONNECTION_HISTORY, "SELECT count(*) FROM sync_job");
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
        assertThat(declared.erased())
                .filteredOn(category -> !SESSION_DATA.contains(category))
                .containsExactlyInAnyOrderElementsOf(tables.keySet());
        // The provider keeps its content: Hephaestus has no row that could show it.
        assertThat(declared.kept()).contains(Kept.PROVIDER_CONTENT);
        assertThat(declared.kept())
                .filteredOn(category -> category != Kept.PROVIDER_CONTENT && category != Kept.CONVERSATIONS)
                .containsExactlyInAnyOrderElementsOf(kept.keySet());

        var keptBefore = counts(kept);
        assertThat(keptBefore)
                .allSatisfy((category, rows) ->
                        assertThat(rows).as("seeded rows of %s", category).isPositive());
        var withWords = tablesWithWords();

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

            assertThat(tablesWithWords())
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
     * A review of the item with a result and with feedback that a conversation delivered.
     */
    public void seedReview(Workspace workspace, long person, String itemKind, long sourceId) {
        seedReview(workspace, person, itemKind, sourceId, null);
    }

    public void seedReview(
            Workspace workspace, long person, String itemKind, long sourceId, @Nullable Long connectionId) {
        var work = practices.work(
                workspace, "disconnected-practice", itemKind, sourceId, ReviewAudience.PERSONAL, connectionId);
        seedReview(workspace, person, work);
    }

    public void seedReview(Workspace workspace, long person, ItemRef selected) {
        seedReview(workspace, person, practices.work(workspace, "disconnected-practice", selected));
    }

    private void seedReview(Workspace workspace, long person, PracticeModelTestFixtures.Work work) {
        var result = practices.checkWithProblem(work, person, WORDS, WORDS);
        var piece = practices.feedback(result, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, WORDS);
        ChatReceipts.insert(jdbc, piece, null, Instant.now());
        assertThat(jdbc.update("""
                WITH decision AS (
                  INSERT INTO feedback_thread_resolution(id,workspace_id,item_id,thread_ref,copy_id,changed_at)
                  SELECT gen_random_uuid(),f.workspace_id,f.item_id,'thread-'||c.id,c.id,now()
                  FROM feedback f JOIN feedback_copy c ON c.feedback_id=f.id AND c.workspace_id=f.workspace_id
                  WHERE f.workspace_id=? AND f.id=? RETURNING workspace_id,id)
                INSERT INTO thread_message(workspace_id,id,generation,wanted,seen,resolve_written)
                SELECT workspace_id,id,1,true,true,false FROM decision
                """, workspace.getId(), piece.getId())).isOne();
    }

    /**
     * A review of an item of another tool, with its feedback.
     *
     * @return the count of its results and its feedback, which a disconnect of another tool keeps
     */
    public String seedOtherReview(Workspace workspace, long person, String itemKind) {
        var work = practices.work(workspace, "other-practice", itemKind, 880_901L);
        var result = practices.checkWithProblem(work, person, OTHER_WORK, OTHER_WORK);
        practices.feedback(result, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, OTHER_WORK);
        return """
                SELECT (SELECT count(*) FROM review_check whole_row WHERE whole_row::text LIKE '%%%1$s%%')
                     * (SELECT count(*) FROM feedback whole_row WHERE whole_row::text LIKE '%%%1$s%%')
                """.formatted(OTHER_WORK);
    }

    /** An ended sync of the connection. */
    public void seedSync(long workspaceId, long connectionId, IntegrationKind kind) {
        insert(
                "sync_job",
                Map.of(
                        "id",
                        880_001L,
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

    private Map<Kept, Long> counts(Map<Kept, String> queries) {
        var counts = new EnumMap<Kept, Long>(Kept.class);
        queries.forEach(
                (category, sql) -> counts.put(category, Objects.requireNonNull(jdbc.queryForObject(sql, Long.class))));
        return counts;
    }

    /**
     * What this session deleted, cascades and the rows that row-level security hides included.
     */
    private Map<String, Long> deletedRows() {
        var deleted = new HashMap<String, Long>();
        jdbc.query("""
                SELECT COALESCE(pg_partition_root(relid), relid::regclass)::text AS name, sum(n_tup_del) AS deleted
                FROM pg_stat_xact_user_tables WHERE schemaname::regnamespace::oid IN""" + OwnSchemas.OIDS + """
                GROUP BY 1
                """, row -> {
            deleted.put(row.getString("name"), row.getLong("deleted"));
        });
        return deleted;
    }

    private Set<String> tablesWithWords() {
        String everyTable = jdbc.queryForList("""
                        SELECT c.oid::regclass::text FROM pg_class c
                        WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                          AND c.relkind IN ('r', 'p') AND NOT c.relispartition
                          AND has_table_privilege(c.oid, 'SELECT')
                        """, String.class).stream()
                .map(table -> """
                        SELECT '%1$s' AS name WHERE EXISTS (
                            SELECT 1 FROM %1$s whole_row WHERE whole_row::text LIKE '%%%2$s%%')
                        """.formatted(table, WORDS))
                .collect(Collectors.joining(" UNION ALL "));
        return new HashSet<>(jdbc.queryForList(everyTable, String.class));
    }

    /** These tables and each table whose rows cannot outlive theirs: its foreign key keeps no row without the parent. */
    private Set<String> withDependents(Set<String> tables) {
        return new HashSet<>(jdbc.queryForList("""
                WITH RECURSIVE gone(id) AS (
                    SELECT c.oid FROM pg_class c
                    WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                      AND c.oid::regclass::text = ANY(string_to_array(?, ','))
                    UNION
                    SELECT f.conrelid FROM pg_constraint f JOIN gone ON f.confrelid = gone.id
                    WHERE f.contype = 'f' AND f.confdeltype NOT IN ('n', 'd'))
                SELECT c.oid::regclass::text FROM pg_class c JOIN gone ON gone.id = c.oid
                """, String.class, String.join(",", tables)));
    }
}
