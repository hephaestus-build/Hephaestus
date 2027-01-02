package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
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

    /** Stands in each seeded text that the disconnect must erase, also where the row around it stays. */
    public static final String WORDS = "words-that-the-disconnect-erases";

    /** The agent runtime holds these in its sessions, not in a table: {@code ToolDisconnectsTest} covers them. */
    private static final Set<Erased> SESSION_DATA = Set.of(Erased.ANSWERS);

    private static final String OTHER_WORK = "a-result-about-other-work-stays";

    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final PracticeModelTestFixtures practices;
    private final FixtureSql fixtureSql;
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
                        "reviews.review_coverage",
                        "reviews.review_check",
                        "reviews.check_person",
                        "reviews.check_finding",
                        "reviews.finding",
                        "reviews.finding_version",
                        "reviews.evidence",
                        "review_item",
                        "review_item_copied_identity"));
        tables.put(Erased.FEEDBACK, Set.of("feedback_response"));
        return tables;
    }

    /** Counts the seeded rows of the categories that every integration keeps. */
    public static Map<Kept, String> keptEverywhere() {
        var counts = new EnumMap<Kept, String>(Kept.class);
        counts.put(
                Kept.WORKSPACE,
                "SELECT count(*) FROM membership m JOIN learning_entry p ON p.workspace_id = m.workspace_id");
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

        // As in the request that disconnects.
        OrganizationJobs.workspace(connection.getWorkspaceId()).run(() -> {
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
                fixtureSql.write(rows -> rows.execute("SET CONSTRAINTS ALL IMMEDIATE"));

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
                        .allSatisfy((category, own) -> assertThat(own)
                                .as("seeded data of %s", category)
                                .containsAnyElementsOf(lost));
            });
        });
    }

    /**
     * A review of the item with a Check, a Finding and the recipient’s response.
     */
    public void seedReview(Workspace workspace, long person, String itemKind, long sourceId) {
        seedReview(workspace, person, itemKind, sourceId, null);
    }

    public void seedReview(
            Workspace workspace, long person, String itemKind, long sourceId, @Nullable Long connectionId) {
        var work = practices.work(
                workspace, "disconnected-practice", itemKind, sourceId, ReviewAudience.PERSONAL, connectionId);
        seedReview(person, work);
    }

    public void seedReview(Workspace workspace, long person, ItemRef selected) {
        seedReview(person, practices.work(workspace, "disconnected-practice", selected));
    }

    private void seedReview(long person, PracticeModelTestFixtures.Work work) {
        var result = practices.checkWithProblem(work, person, WORDS, WORDS);
        fixtureSql.write(rows -> PracticeModelTestFixtures.response(rows, result, WORDS));
    }

    /**
     * A review of an item of another tool, with its response.
     *
     * @return the count of its Checks and its responses, which a disconnect of another tool keeps
     */
    public String seedOtherReview(Workspace workspace, long person, String itemKind) {
        var work = practices.work(workspace, "other-practice", itemKind, 880_901L);
        var result = practices.checkWithProblem(work, person, OTHER_WORK, OTHER_WORK);
        fixtureSql.write(rows -> PracticeModelTestFixtures.response(rows, result, OTHER_WORK));
        return """
                SELECT (SELECT count(*) FROM review_check whole_row WHERE whole_row::text LIKE '%%%1$s%%')
                     * (SELECT count(*) FROM feedback_response whole_row WHERE whole_row::text LIKE '%%%1$s%%')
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
        queries.forEach((category, sql) -> counts.put(
                category, fixtureSql.read(rows -> Objects.requireNonNull(rows.queryForObject(sql, Long.class)))));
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
        return fixtureSql.read(DisconnectErasureCheck::tablesWithWords);
    }

    /** The owner reads the words, because rows of a person open only to their account. */
    private static Set<String> tablesWithWords(JdbcTemplate rows) {
        String everyTable = rows.queryForList("""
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
        return new HashSet<>(PostgreSQLTestContainer.ownerJdbc().queryForList(everyTable, String.class));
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
