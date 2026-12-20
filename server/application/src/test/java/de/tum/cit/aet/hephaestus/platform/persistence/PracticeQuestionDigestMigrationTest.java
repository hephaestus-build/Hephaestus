package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class PracticeQuestionDigestMigrationTest {
    private static final String CHANGELOG = "-fix-practice-question-digest.xml";
    private static final String HISTORY = """
            SELECT jsonb_build_array(id, definition, identity_key, comparability_class)::text
            FROM practice_version WHERE workspace_id = 979001 ORDER BY id
            """;
    private static final String POINTS = """
            SELECT to_jsonb(g)::text FROM growth_point g WHERE workspace_id = 979001 ORDER BY id
            """;

    private static final String DIGESTS = """
            SELECT id || ' ' || review_digest FROM practice_version WHERE workspace_id = 979001 ORDER BY id
            """;

    private static final String RESULT_VERSIONS = """
            FROM result r JOIN practice p ON p.id = r.practice_id
            JOIN practice_version pinned ON pinned.id = r.practice_version_id
            JOIN practice_version latest ON latest.id = p.current_version_id
            """;
    private static final String CURRENT_RESULTS = "SELECT right(r.id::text, 6) " + RESULT_VERSIONS + """
            WHERE right(r.id::text, 6) IN ('992521', '992522') AND pinned.review_digest = latest.review_digest
            ORDER BY r.id
            """;
    private static final String OTHER_RESULTS =
            "SELECT r.id || ' ' || (pinned.review_digest = latest.review_digest) " + RESULT_VERSIONS + """
            WHERE r.practice_id NOT IN (992501, 992502) ORDER BY r.id
            """;

    /** Only the version that asks a question gets a new digest, and every fact that was written with it stays. */
    @Test
    void shouldRefreshOnlyTheVersionsThatAskQuestions() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "question_digest_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        try (var input = Objects.requireNonNull(
                getClass().getResourceAsStream("/db/practice-identity/practice-identity.seed.sql"))) {
            PracticeMigrationFixture.execute(database, new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        PracticeMigrationFixture.execute(database, """
                INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, identity_key,
                    comparability_class)
                SELECT 979020, workspace_id, practice_id, 2, asked.definition, identity_key,
                    practice_review_digest(asked.definition)
                FROM practice_version
                CROSS JOIN LATERAL (SELECT definition || '{"questions":[{"key":"names-change",
                    "text":" Does the description name the change? "}]}'::jsonb AS definition) AS asked
                WHERE id = 979005;
                INSERT INTO membership(workspace_id, account_id, role) VALUES (979001, 979011, 'MEMBER');
                INSERT INTO growth_point(id, portable_id, revision, workspace_id, account_id, made_by,
                    identity_key, comparability_class, canonical_item_key, outcome, occurred_week, state)
                SELECT gen_random_uuid(), gen_random_uuid(), 1, workspace_id, 979011, 'REVIEW',
                    identity_key, comparability_class, repeat('a', 64), 'MET', DATE '2026-11-23', 'ACTIVE'
                FROM practice_version WHERE workspace_id = 979001 AND id = 979003;
                """);
        var history = PracticeMigrationFixture.column(database, HISTORY);
        var points = PracticeMigrationFixture.column(database, POINTS);
        var digests = PracticeMigrationFixture.column(database, DIGESTS);
        assertThat(history).hasSize(5);
        assertThat(points).hasSize(1);
        assertThat(digests).allMatch(row -> row.contains(" v7:"));
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            var upgraded = PracticeMigrationFixture.column(database, DIGESTS);
            assertThat(upgraded.subList(0, 4)).isEqualTo(digests.subList(0, 4));
            assertThat(upgraded.get(4)).startsWith("979020 v8:");
            checkStored(database);
            assertThat(PracticeMigrationFixture.column(database, HISTORY)).isEqualTo(history);
            assertThat(PracticeMigrationFixture.column(database, POINTS)).isEqualTo(points);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, DIGESTS)).isEqualTo(digests);
            checkStored(database);
            assertThat(PracticeMigrationFixture.column(database, HISTORY)).isEqualTo(history);
            assertThat(PracticeMigrationFixture.column(database, POINTS)).isEqualTo(points);
        }
    }

    /**
     * A result is current while its version and the practice's current version have one digest. Triggers stay off for
     * the setup, as for the history rows: it gives the version of a finished result a question.
     */
    @Test
    void shouldMakeOnlyTheResultOfAChangedQuestionStale() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                UPDATE practice_version SET definition = definition
                    || '{"questions":[{"key":"names-change","text":"Does the title name the change?"}]}'
                WHERE id = 992511;
                INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, identity_key,
                    comparability_class)
                SELECT CASE id WHEN 992511 THEN 992901 ELSE 992902 END, workspace_id, practice_id, 99,
                    CASE id WHEN 992511 THEN definition
                        || '{"questions":[{"key":"names-change","text":"Does the description name the change?"}]}'
                        ELSE definition END,
                    identity_key, comparability_class
                FROM practice_version WHERE id IN (992511, 992512);
                UPDATE practice SET current_version_id = CASE id WHEN 992501 THEN 992901 ELSE 992902 END
                WHERE id IN (992501, 992502);
                """);
        var others = PracticeMigrationFixture.column(database, OTHER_RESULTS);
        assertThat(others).isNotEmpty();
        assertThat(PracticeMigrationFixture.column(database, CURRENT_RESULTS)).containsExactly("992521", "992522");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, CURRENT_RESULTS))
                    .containsExactly("992522");
            assertThat(PracticeMigrationFixture.column(database, OTHER_RESULTS)).isEqualTo(others);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, CURRENT_RESULTS))
                    .containsExactly("992521", "992522");
        }
    }

    /** The stored column of every version is what the function returns now. */
    private static void checkStored(TestDatabase database) {
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT id::text FROM practice_version
                WHERE workspace_id = 979001 AND review_digest <> practice_review_digest(definition)
                """)).isEmpty();
    }
}
