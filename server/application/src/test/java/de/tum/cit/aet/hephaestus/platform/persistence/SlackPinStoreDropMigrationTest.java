package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Dropping the Slack DM producer pin store loses no row: a populated table stops the migration. The rollback restores
 * the previous table and column.
 */
@Tag("database")
class SlackPinStoreDropMigrationTest {
    private static final String CHANGELOG = "-chore-drop-slack-dm-pin-store.xml";
    private static final String CONTEXT = "prod";

    /** Every column and constraint of the pin table, and the connection column. */
    private static final String CATALOG = """
            SELECT line FROM (
                SELECT 'column ' || table_name || '.' || column_name || ' ' || data_type || ' '
                    || coalesce(character_maximum_length::text, '') || ' ' || is_nullable || ' '
                    || coalesce(column_default, '') AS line
                FROM information_schema.columns
                WHERE table_schema = 'public' AND (table_name = 'slack_dm_producer_pin'
                    OR (table_name = 'connection' AND column_name = 'slack_dm_pinning_started_at'))
                UNION ALL
                SELECT 'constraint ' || conname || ' ' || pg_get_constraintdef(oid)
                FROM pg_constraint WHERE conrelid::regclass::text = 'slack_dm_producer_pin'
            ) catalog ORDER BY line
            """;

    private static final String PIN = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979600, 'slack-pin-drop', 'Slack pin drop', 'slack-pin-drop', 'ORG', 'ACTIVE');
            INSERT INTO connection(id, workspace_id, kind, state, instance_key, config)
            VALUES (979600, 979600, 'SLACK', 'ACTIVE', 'TPINDROP', '{"type":"SLACK","teamId":"TPINDROP"}'::jsonb);
            INSERT INTO slack_dm_producer_pin(workspace_id, connection_id, team_id, channel_id, source_ts, producer)
            VALUES (979600, 979600, 'TPINDROP', 'DPINDROP', '1796065038.000001', 'MENTOR');
            """;

    @Test
    void shouldDropTheStoreAndRestoreItOnRollback() throws Exception {
        var owner = database("slack_pin_drop_");
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        List<@Nullable String> before = PracticeMigrationFixture.column(owner, CATALOG);
        assertThat(before).as("the previous release has the store").isNotEmpty();

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(owner, CATALOG)).isEmpty();

        liquibase(owner, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(owner, CATALOG)).containsExactlyElementsOf(before);

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(owner, CATALOG)).isEmpty();
    }

    @Test
    void shouldStopTheMigrationWhenAPinRowExists() throws Exception {
        var owner = database("slack_pin_kept_");
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(owner, PIN);

        assertThatThrownBy(() -> liquibase(
                        owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG)))
                .hasStackTraceContaining("slack_dm_producer_pin holds rows");
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT channel_id FROM slack_dm_producer_pin WHERE workspace_id = 979600"))
                .containsExactly("DPINDROP");
    }

    private static TestDatabase database(String prefix) throws Exception {
        String name = prefix + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private interface LiquibaseStep {
        void run(Liquibase liquibase) throws Exception;
    }

    private static void liquibase(TestDatabase database, LiquibaseStep step) throws Exception {
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            step.run(liquibase);
        }
    }
}
