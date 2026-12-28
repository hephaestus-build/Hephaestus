package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

@Tag("database")
class RemovePracticeComparabilityMigrationTest {
    private static final String CHANGELOG = "-refactor-practices-no-comparability.xml";
    private static final String VERSION = """
            SELECT jsonb_build_array(id, definition, review_digest, meaning_key)::text
            FROM practice_version WHERE id = 978005
            """;

    @Test
    void shouldRemoveGrowthStorageAndPreserveTheReviewAndOpenErasure() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "remove_comparability_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedFeedbackParent(database);
        PracticeMigrationFixture.execute(database, """
            UPDATE practice_version
            SET identity_key = 'local/978001/978004', comparability_class = review_digest
            WHERE id = 978005;
            INSERT INTO growth_point (id, portable_id, revision, workspace_id, account_id, made_by,
                identity_key, comparability_class, canonical_item_key, outcome, occurred_week, state, work_ref)
            SELECT gen_random_uuid(), gen_random_uuid(), 1, workspace_id, 978003, 'REVIEW',
                'software-engineering/explain-purpose', comparability_class, repeat('a',64),
                'MET', DATE '2026-12-28', 'ACTIVE', 978006 FROM practice_version WHERE id = 978005;
            INSERT INTO person_data_request (id, state, created_at, expires_at, version,
                selections_json, counts_json, completed_json)
            VALUES ('00000000-0000-0000-0000-000000978080', 'ERASING', now(), now() + interval '1 day', 0,
                '{"growth_point":{"rows":[]},"result_mark":{"rows":[]}}',
                '{"growth_point":1,"result_mark":2}',
                '{"growth_point":{"count":1,"completedAt":"2026-12-28T00:00:00Z"},
                  "result_mark":{"count":0,"completedAt":"2026-12-28T00:00:00Z"}}');
            INSERT INTO privacy_journal (entry_id, kind, refs)
            VALUES ('00000000-0000-0000-0000-000000978081', 'GROWTH_DELETED', '{"growthPointId":7}');
            """);
        var seed = new ClassPathResource("db/cutover-seeds/growth-point-erasure.seed.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        var expect = new ClassPathResource("db/cutover-seeds/growth-point-erasure.expect.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        PracticeMigrationFixture.execute(database, seed);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, expect))
                .hasStackTraceContaining("The erasure preview must keep the selection and count of result marks.");

        var before = PracticeMigrationFixture.column(database, VERSION);
        assertThat(before).hasSize(1);
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT outcome FROM growth_point WHERE account_id=978003"))
                .containsExactly("MET");

        upgrade(database);
        assertMigrated(database, before, expect);

        // A crash can leave committed DDL without its Liquibase history row.
        PracticeMigrationFixture.execute(
                database, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
        upgrade(database);
        assertMigrated(database, before, expect);

        PracticeMigrationFixture.execute(
                database, "DELETE FROM person_data_request WHERE id='00000000-0000-0000-0000-000000978083'");
        PracticeMigrationFixture.execute(database, seed);
        PracticeMigrationFixture.execute(database, expect);
    }

    private static void upgrade(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static void assertMigrated(TestDatabase database, List<@Nullable String> before, String expect) {
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT (to_regclass('public.growth_point') IS NULL)::text
            """)).containsExactly("true");
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT column_name FROM information_schema.columns
            WHERE table_schema='public' AND table_name='practice_version'
              AND column_name IN ('identity_key', 'comparability_class')
            """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(database, VERSION)).isEqualTo(before);
        PracticeMigrationFixture.execute(database, expect);
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT jsonb_build_array(state, selections_json::jsonb, counts_json::jsonb, completed_json::jsonb)::text
            FROM person_data_request WHERE id='00000000-0000-0000-0000-000000978080'
            """)).containsExactly("""
            ["ERASING", {"result_mark": {"rows": []}}, {"result_mark": 2}, {"result_mark": {"count": 0, "completedAt": "2026-12-28T00:00:00Z"}}]
            """.strip());
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT kind || ':' || (refs ->> 'growthPointId') FROM privacy_journal
            WHERE entry_id='00000000-0000-0000-0000-000000978081'
            """)).containsExactly("GROWTH_DELETED:7");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, "UPDATE practice_version SET number=9 WHERE id=978005"))
                .hasStackTraceContaining("practice versions are immutable");
    }
}
