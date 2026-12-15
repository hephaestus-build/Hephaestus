package de.tum.cit.aet.hephaestus.core.database;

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

    @Test
    void shouldRefreshStoredDigestsAndKeepHistoricalIdentities() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "review_digest_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        try (var input = Objects.requireNonNull(
                getClass().getResourceAsStream("/db/practice-identity/practice-identity.seed.sql"))) {
            PracticeMigrationFixture.execute(database, new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        var original = PracticeMigrationFixture.column(database, HISTORY);
        assertThat(original).hasSize(4);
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
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            checkDigests(database, "v6:");
            assertThat(PracticeMigrationFixture.column(database, HISTORY)).isEqualTo(original);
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
