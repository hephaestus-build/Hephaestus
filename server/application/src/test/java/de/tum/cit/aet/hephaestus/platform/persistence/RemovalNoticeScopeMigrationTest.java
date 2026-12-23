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

/** A Slack removal notice of an earlier version gets the scope by which the claim knows it. */
@Tag("database")
class RemovalNoticeScopeMigrationTest {
    private static final String CHANGELOG = "-fix-removal-notice-scope.xml";

    /** Every column of the seeded events except the scope. */
    private static final String OTHER_COLUMNS = """
            SELECT (to_jsonb(e) - 'scope_key')::text FROM provider_event e WHERE id BETWEEN 973001 AND 973007 ORDER BY id
            """;

    /** The scope that the earlier version gives each seeded event: the subject without its event. */
    private static final String EARLIER_SCOPES = """
            SELECT scope_key = workspace_id || ':' || regexp_replace(subject, '[.][^.]*$', '')
            FROM provider_event WHERE id BETWEEN 973001 AND 973007 ORDER BY id
            """;

    /** The rollback gives each notice its earlier scope back, and the upgrade then runs again. */
    @Test
    void shouldGiveEachOpenOrDeadNoticeItsScopeAndTheEarlierOneOnRollback() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, file("removal-notice-scope.seed.sql"));
        var before = PracticeMigrationFixture.column(owner, OTHER_COLUMNS);
        assertThat(before).hasSize(7);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            for (int run = 1; run <= 2; run++) {
                PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

                PracticeMigrationFixture.execute(owner, file("removal-notice-scope.expect.sql"));
                assertThat(PracticeMigrationFixture.column(owner, OTHER_COLUMNS))
                        .as("run %s", run)
                        .isEqualTo(before);

                PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
                assertThat(PracticeMigrationFixture.column(owner, EARLIER_SCOPES))
                        .as("rollback %s", run)
                        .hasSize(7)
                        .containsOnly("t");
                assertThat(PracticeMigrationFixture.column(owner, OTHER_COLUMNS))
                        .as("rollback %s", run)
                        .isEqualTo(before);
            }
        }
    }

    /** The release upgrade test runs the seed also on a release that has the change set. */
    @Test
    void shouldAcceptTheSeedOfAReleaseThatHasTheChangeSet() throws Exception {
        var owner = database();
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, file("removal-notice-scope.seed.sql"));

        PracticeMigrationFixture.execute(owner, file("removal-notice-scope.expect.sql"));
    }

    private static TestDatabase database() {
        String name = "removal_notice_scope_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static String file(String name) throws Exception {
        try (var input = Objects.requireNonNull(
                RemovalNoticeScopeMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
