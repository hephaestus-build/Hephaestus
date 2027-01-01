package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.diagnostics.FailureAnalysis;

@Tag("integration")
class LiquibaseBaselineIntegrationTest {

    private static final String MASTER = "db/master.xml";
    private static final String BASELINE = "db/changelog/1.0.0/baseline.xml";
    private static final String TAG = "1.0.0-baseline";
    private static final String GUARD_REFUSAL = "Install Hephaestus 1.0 in an empty PostgreSQL 18 or 19 database.";

    @Test
    void shouldAllowZeroButNotANegativeDefaultForNewWorkspaceBudgets() throws Exception {
        var database = emptyDatabase();
        update(database, "prod");
        String budget = "SELECT coalesce(new_workspace_monthly_llm_budget_usd::text, 'unset')"
                + " || '/' || new_workspace_llm_budget_unlimited FROM instance_llm_settings WHERE id = 1";
        assertThat(query(database, budget)).containsExactly("unset/false");
        assertThatThrownBy(() -> execute(
                        database,
                        "UPDATE instance_llm_settings SET new_workspace_monthly_llm_budget_usd = -1.00 WHERE id = 1"))
                .hasMessageContaining("ck_instance_llm_settings_new_workspace_budget");
        execute(database, "UPDATE instance_llm_settings SET new_workspace_monthly_llm_budget_usd = 0.00 WHERE id = 1");
        assertThat(query(database, budget)).containsExactly("0.00/false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldSeedOnlyTheFirstRowsWhenADatabaseIsNew(String context) throws Exception {
        TestDatabase database = emptyDatabase();
        updateToBaseline(database, context);

        assertThat(query(database, "SELECT type || ':' || server_url FROM identity_provider ORDER BY id"))
                .containsExactly("GITHUB:https://github.com", "GITLAB:https://gitlab.com", "SLACK:https://slack.com");
        assertThat(query(database, "SELECT nextval('git_provider_id_seq')::text"))
                .containsExactly("4");
        assertThat(query(database, """
            SELECT concat_ws(':', s.id, s.engaged, s.reason, s.changed_at, p.version, s.changed_by_account_id,
                p.public_usage_allowed) FROM silent_mode s JOIN public_usage_policy p USING (id)
            """)).containsExactly("1:t:0");
        assertThat(query(database, """
            SELECT concat_ws(':', id, allowed_egress_hosts, allow_workspace_connections, updated_at, updated_by_account_id)
            FROM instance_llm_settings
            """)).containsExactly("1:t");
        assertThat(query(database, "SELECT purse FROM llm_budget WHERE monthly_usd IS NULL ORDER BY purse"))
                .containsExactly("INSTALLATION", "PERSONAL");
        assertThat(query(database, "SELECT engaged::text FROM emergency_stop")).containsExactly("false");
        assertThat(query(database, "SELECT provider_changes_held::text FROM connection_public_address"))
                .containsExactly("false");
        assertThat(query(database, """
            SELECT concat_ws(':', parent_table, control, partition_interval, premake, retention, retention_keep_table,
                retention_keep_index, infinite_time_partitions)
            FROM partman.part_config
            """)).containsExactly("public.auth_event:occurred_at:1 mon:2:12 months:f:f:t");
        assertThat(query(database, """
            SELECT relname FROM pg_class
            WHERE relnamespace = 'public'::regnamespace AND relkind = 'r' AND NOT relispartition
              AND relname NOT IN ('identity_provider', 'silent_mode', 'public_usage_policy', 'instance_llm_settings',
                                  'connection_public_address', 'emergency_stop', 'llm_budget',
                                  'databasechangelog', 'databasechangeloglock')
              AND (xpath('/row/n/text()', query_to_xml(format('SELECT count(*) AS n FROM %I', relname), false, true, '')))[1]::text::bigint > 0
            """)).as("every other table starts empty").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldAppendOnlyAuditRowsInProdAndRunPartitionsWhenADatabaseIsNew(String context) throws Exception {
        TestDatabase database = emptyDatabase();
        updateToBaseline(database, context);

        execute(database, "INSERT INTO auth_event (event_type, result) VALUES ('LOGIN', 'SUCCESS')");
        assertThat(query(database, "SELECT (tableoid <> 'public.auth_event_default'::regclass)::text FROM auth_event"))
                .containsExactly("true");
        if (context.equals("prod")) {
            assertThatThrownBy(() -> execute(database, "UPDATE auth_event SET details = '{}'::jsonb"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("auth_event is append-only");
            assertThatThrownBy(() -> execute(database, "DELETE FROM auth_event"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("auth_event is append-only");
        } else {
            execute(database, "UPDATE auth_event SET details = '{}'::jsonb");
            execute(database, "DELETE FROM auth_event");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldInstallTheWholeChainOnceWhenADatabaseIsNew(String context) throws Exception {
        TestDatabase database = emptyDatabase();
        update(database, context);
        List<String> history = history(database);
        assertThat(history).anyMatch(row -> row.startsWith(BASELINE + "::1.0.0-tag:"));

        update(database, context);

        assertThat(history(database)).isEqualTo(history);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldRefuseWithoutChangesWhenADatabaseIsOlderThanTheStartingSchema(String context) throws Exception {
        TestDatabase database = emptyDatabase();
        updateToBaseline(database, context);
        execute(database, "DELETE FROM databasechangelog WHERE id = '1.0.0'");
        rejectDdl(database);
        List<String> history = history(database);

        Throwable refusal = catchThrowable(() -> update(database, context));
        assertThat(refusal).isInstanceOf(LiquibaseException.class).hasStackTraceContaining(GUARD_REFUSAL);
        // Logs drop exception messages, so the startup failure analysis is where an operator reads the refusal.
        assertThat(new LiquibaseRefusalFailureAnalyzer().analyze(refusal))
                .extracting(FailureAnalysis::getDescription)
                .asString()
                .contains(GUARD_REFUSAL);
        try (Liquibase liquibase = liquibase(database)) {
            assertThatThrownBy(() -> liquibase.changeLogSync(TAG, new Contexts(context), new LabelExpression()))
                    .isInstanceOf(LiquibaseException.class)
                    .hasStackTraceContaining(GUARD_REFUSAL);
        }

        assertThat(history(database)).isEqualTo(history);
    }

    @ParameterizedTest
    @ValueSource(strings = {"author", "filename"})
    void shouldRefuseAFalseIdentityOfTheStartingSchema(String field) throws Exception {
        TestDatabase database = emptyDatabase();
        updateToBaseline(database, "prod");
        // Only the identity is false.
        execute(database, "UPDATE databasechangelog SET " + field + " = 'false' WHERE id = '1.0.0'");

        assertThatThrownBy(() -> update(database, "prod")).hasStackTraceContaining(GUARD_REFUSAL);
    }

    @Test
    void shouldStopWithoutRecordingTheBaselineWhenASchemaExistsWithoutHistory() throws Exception {
        TestDatabase database = emptyDatabase();
        execute(database, "CREATE TABLE workspace (id bigint PRIMARY KEY)");

        Throwable refusal = catchThrowable(() -> update(database, "prod"));
        String expected = "This database already has a schema, but no history of Hephaestus";
        assertThat(refusal).isInstanceOf(LiquibaseException.class).hasStackTraceContaining(expected);
        assertThat(new LiquibaseRefusalFailureAnalyzer().analyze(refusal))
                .extracting(FailureAnalysis::getDescription)
                .asString()
                .contains(expected);

        assertThat(query(database, "SELECT count(*)::text FROM databasechangelog"))
                .containsExactly("0");
    }

    @Test
    void shouldRecoverStaleLockAndAllowSubsequentUpdate() throws Exception {
        TestDatabase database = emptyDatabase();
        update(database, "prod");
        execute(database, """
            UPDATE databasechangeloglock
            SET locked = true, lockgranted = now(), lockedby = 'simulated-stale-host' WHERE id = 1
            """);

        try (Liquibase liquibase = liquibase(database)) {
            liquibase.forceReleaseLocks();
        }

        assertThat(query(database, "SELECT locked::text FROM databasechangeloglock WHERE id = 1"))
                .containsExactly("false");
        update(database, "prod");
    }

    private static void rejectDdl(TestDatabase database) throws SQLException {
        execute(database, """
            CREATE FUNCTION reject_upgrade_ddl() RETURNS event_trigger LANGUAGE plpgsql AS $$
            BEGIN RAISE EXCEPTION 'refused upgrade must not execute DDL'; END $$;
            CREATE EVENT TRIGGER reject_upgrade_ddl ON ddl_command_start EXECUTE FUNCTION reject_upgrade_ddl();
            """);
    }

    private static List<String> history(TestDatabase database) throws SQLException {
        return query(
                database,
                "SELECT filename || '::' || id || ':' || coalesce(md5sum, '') FROM databasechangelog ORDER BY orderexecuted, id");
    }

    private static TestDatabase emptyDatabase() {
        return PostgreSQLTestContainer.createDatabase(
                "baseline_" + UUID.randomUUID().toString().replace("-", ""));
    }

    private static Liquibase liquibase(TestDatabase database) throws Exception {
        return new Liquibase(
                MASTER,
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(open(database))));
    }

    private static void update(TestDatabase database, String context) throws Exception {
        try (Liquibase liquibase = liquibase(database)) {
            liquibase.update(new Contexts(context));
        }
    }

    private static void updateToBaseline(TestDatabase database, String context) throws Exception {
        try (Liquibase liquibase = liquibase(database)) {
            liquibase.update(TAG, new Contexts(context), new LabelExpression());
        }
    }

    private static Connection open(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }

    private static void execute(TestDatabase database, String sql) throws SQLException {
        try (Connection connection = open(database);
                var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> query(TestDatabase database, String sql) throws SQLException {
        try (Connection connection = open(database);
                var statement = connection.createStatement();
                var rows = statement.executeQuery(sql)) {
            List<String> values = new ArrayList<>();
            while (rows.next()) {
                values.add(Objects.requireNonNull(rows.getString(1)));
            }
            return values;
        }
    }
}
