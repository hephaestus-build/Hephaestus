package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.IsolatedTests;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

@Tag("integration")
@ResourceLock(providers = IsolatedTests.class)
class ProviderResourceOperationMigrationIntegrationTest {
    private static final String SLACK_CONNECTION = "20261222151000-feat-slack-connection.xml";

    @Test
    void shouldRemoveOnlyTheRecordsOfSlackAuthorizations() throws Exception {
        TestDatabase database = PostgreSQLTestContainer.createDatabase(
                "repair_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", SLACK_CONNECTION);
        for (String type : List.of("OAUTH_EXCHANGE", "BOT_USER")) {
            PracticeMigrationFixture.execute(
                    database,
                    "INSERT INTO provider_resource_repair (id, identity_hash, kind, origin, resource_type, parent_id, resource_id, state, created_at, updated_at, next_attempt_at, version, attempt_epoch, removal_attempts) VALUES (gen_random_uuid(), '"
                            + type
                            + "', 'SLACK', 'https://slack.com', '"
                            + type
                            + "', 'T1', 'U1', 'AWAITING_CONFIRMATION', clock_timestamp(), clock_timestamp(), clock_timestamp(), 0, 0, 1)");
        }
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", SLACK_CONNECTION);
        }
        assertThat(PracticeMigrationFixture.column(database, "SELECT resource_type FROM provider_resource_repair"))
                .containsExactly("BOT_USER");
    }
}
