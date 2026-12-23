package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ProviderEventHandlerMigrationTest {
    private static final String CHANGELOG = "-fix-claim-only-supported-events.xml";

    @Test
    void keepsPendingRowsAndIndexesOnlyQueuedEvents() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("provider_event_handler");
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO provider_event (provider, subject, scope_key, delivery_key, payload, state,
                    attempt, failures, lease_epoch)
                VALUES ('github', 'github.?.?.installation', 'installation:github.?.?', 'upgrade-row',
                    '{}'::bytea, 'QUEUED', 2, 1, 2)
                """);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT state FROM provider_event WHERE delivery_key = 'upgrade-row' AND handler_key IS NULL
                      AND lock_wait_started_at IS NULL
                    """)).containsExactly("QUEUED");
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_provider_event_handler'
                    """))
                    .singleElement()
                    .asString()
                    .contains("(handler_key, available_at, id) WHERE", "state", "'QUEUED'");
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT state FROM provider_event WHERE delivery_key = 'upgrade-row' AND attempt = 2 AND failures = 1
                      AND to_regclass('idx_provider_event_handler') IS NULL
                      AND NOT EXISTS (SELECT FROM information_schema.columns WHERE table_name = 'provider_event'
                          AND column_name IN ('handler_key', 'lock_wait_started_at'))
                    """)).containsExactly("QUEUED");
        }
    }
}
