package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A suspension by GitHub stays at the connection. The upgrade activates each workspace that only GitHub suspended. */
@Tag("database")
class GitHubSuspensionMigrationTest {
    private static final String CHANGELOG = "-fix-github-suspension-stops-only-github.xml";
    private static final String RENAME = "-refactor-connection-names.xml";

    /** The seed runs on each schema an upgrade can start from: the oldest, with both names of the column, and this one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "first-names", "before", "after"})
    void shouldActivateOnlyTheWorkspaceThatGitHubAloneSuspended(String release) throws Exception {
        var owner = database();
        switch (release) {
            case "baseline" -> {
                try (var connection = connect(owner);
                        var liquibase = liquibase(connection)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "first-names" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", RENAME);
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, seed("github-suspension.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("github-suspension.expect.sql"));
    }

    @Test
    void shouldKeepAClosingAClosedAndADeletedWorkspaceAndRollBack() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status,
                                       suspended_by_provider_at, closing_at, deletion_requested_at)
                VALUES (983211, 'suspended', 'Suspended', 'suspended', 'ORG', 'SUSPENDED', now(), NULL, NULL),
                       (983212, 'closing', 'Closing', 'closing', 'ORG', 'SUSPENDED', now(), now(), NULL),
                       (983213, 'deleted', 'Deleted', 'deleted', 'ORG', 'SUSPENDED', now(), NULL, now()),
                       (983214, 'closed', 'Closed', 'closed', 'ORG', 'PURGED', now(), NULL, NULL);
                INSERT INTO agent_run (id, kind, band, concurrency_key, deadline, hold_reason)
                VALUES ('00000000-0000-4000-8000-000000983211', 'DRAFT_REPORT', 'BACKGROUND',
                        'draft:00000000-0000-4000-8000-000000983211:1', now() + interval '1 hour', 'SOURCE')
                """);

        try (var connection = connect(owner);
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(
                            PracticeMigrationFixture.column(
                                    owner,
                                    "SELECT slug || ':' || status FROM workspace WHERE id BETWEEN 983211 AND 983214 ORDER BY id"))
                    .containsExactly("suspended:ACTIVE", "closing:SUSPENDED", "deleted:SUSPENDED", "closed:PURGED");
            PracticeMigrationFixture.execute(owner, "UPDATE agent_run SET hold_reason = 'SOURCE_PAUSED'");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, "SELECT hold_reason FROM agent_run"))
                    .containsOnlyNulls();
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static TestDatabase database() {
        String name = "github_suspension_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static Connection connect(TestDatabase database) throws Exception {
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String seed(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                GitHubSuspensionMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
