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
class PracticeReviewDigestMigrationTest {
    private static final String CHANGELOG = "-feat-practice-review-context.xml";
    private static final String HISTORY = """
            SELECT jsonb_build_array(id, definition, identity_key, comparability_class)::text
            FROM practice_version WHERE workspace_id = 979001 ORDER BY id
            """;
    private static final String POINTS = """
            SELECT to_jsonb(g)::text FROM growth_point g WHERE workspace_id = 979001 ORDER BY id
            """;

    @Test
    void shouldRefreshStoredDigestsAndKeepHistoricalIdentitiesAndGrowthPoints() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "review_digest_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        try (var input = Objects.requireNonNull(
                getClass().getResourceAsStream("/db/practice-identity/practice-identity.seed.sql"))) {
            PracticeMigrationFixture.execute(database, new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        PracticeMigrationFixture.execute(database, """
                INSERT INTO membership(workspace_id, account_id, role) VALUES (979001, 979011, 'MEMBER');
                INSERT INTO growth_point(id, portable_id, revision, workspace_id, account_id, made_by,
                    identity_key, comparability_class, canonical_item_key, outcome, occurred_week, state)
                SELECT gen_random_uuid(), gen_random_uuid(), 1, workspace_id, 979011, 'REVIEW',
                    identity_key, comparability_class, repeat(work, 64), outcome, DATE '2026-11-23', 'ACTIVE'
                FROM practice_version CROSS JOIN (VALUES ('a', 'MET'), ('b', 'NOT_MET')) AS points(work, outcome)
                WHERE workspace_id = 979001 AND id = 979003;
                """);
        var original = PracticeMigrationFixture.column(database, HISTORY);
        var points = PracticeMigrationFixture.column(database, POINTS);
        assertThat(original).hasSize(4);
        assertThat(points).hasSize(2);
        checkDigests(database, "v6:");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            checkDigests(database, "v7:");
            assertThat(PracticeMigrationFixture.column(database, HISTORY)).isEqualTo(original);
            assertThat(PracticeMigrationFixture.column(database, POINTS)).isEqualTo(points);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            checkDigests(database, "v6:");
            assertThat(PracticeMigrationFixture.column(database, HISTORY)).isEqualTo(original);
            assertThat(PracticeMigrationFixture.column(database, POINTS)).isEqualTo(points);
        }
    }

    private static void checkDigests(TestDatabase database, String prefix) {
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT left(review_digest, 3) FROM practice_version
                WHERE workspace_id = 979001 AND review_digest = practice_review_digest(definition)
                GROUP BY left(review_digest, 3) HAVING count(*) = 4
                """)).containsExactly(prefix);
    }
}
