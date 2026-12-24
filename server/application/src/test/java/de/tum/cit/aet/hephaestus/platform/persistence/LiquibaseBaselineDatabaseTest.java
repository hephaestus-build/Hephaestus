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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

/**
 * The 1.0 baseline replaced the 0.x chain. A new database runs it. The guard in {@code db/master.xml} refuses a history
 * from before 1.0.0-rc.1 before anything changes. The migrate run refuses a database below the upgrade floor first
 * ({@link UpgradeFloorDatabaseTest}).
 */
@Tag("database")
class LiquibaseBaselineDatabaseTest {

    private static final String MASTER = "db/master.xml";
    private static final String BASELINE = "db/changelog/1.0.0/baseline.xml";
    private static final String TAG = "1.0.0-baseline";
    private static final String RC1_LAST_FILE = "db/changelog/next/20261101103000-erasure-history-redaction.xml";
    private static final String RC1_LAST = "1793504565891-1";
    private static final String GUARD_REFUSAL = "install 1.0.0-rc.1 and complete its upgrade first";

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldSeedTheRowsOfRc1AndNothingElseWhenADatabaseIsNew(String context) throws Exception {
        TestDatabase database = baselineDatabase(context);

        assertThat(query(database, "SELECT type || ':' || server_url FROM identity_provider ORDER BY id"))
                .containsExactly("GITHUB:https://github.com", "GITLAB:https://gitlab.com", "SLACK:https://slack.com");
        assertThat(query(database, "SELECT nextval('git_provider_id_seq')::text"))
                .containsExactly("4");
        assertThat(query(database, """
            SELECT concat_ws(':', id, silent_mode_engaged, silent_mode_reason, silent_mode_changed_at, version,
                silent_mode_changed_by_account_id, public_activity_allowed) FROM instance_settings
            """)).containsExactly("1:t:0");
        assertThat(query(database, """
            SELECT concat_ws(':', id, allowed_egress_hosts, allow_workspace_connections, updated_at, updated_by_account_id)
            FROM instance_llm_settings
            """)).containsExactly("1:t");
        assertThat(query(database, """
            SELECT concat_ws(':', parent_table, control, partition_interval, premake, retention, retention_keep_table,
                retention_keep_index, infinite_time_partitions)
            FROM partman.part_config
            """)).containsExactly("public.auth_event:occurred_at:1 mon:2:12 months:f:f:t");
        assertThat(query(database, """
            SELECT relname FROM pg_class
            WHERE relnamespace = 'public'::regnamespace AND relkind = 'r' AND NOT relispartition
              AND relname NOT IN ('identity_provider', 'instance_settings', 'instance_llm_settings',
                                  'databasechangelog', 'databasechangeloglock')
              AND (xpath('/row/n/text()', query_to_xml(format('SELECT count(*) AS n FROM %I', relname), false, true, '')))[1]::text::bigint > 0
            """)).as("every other table starts empty").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldAppendOnlyAuditRowsInProdAndRunPartitionsWhenADatabaseIsNew(String context) throws Exception {
        TestDatabase database = baselineDatabase(context);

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
        TestDatabase database = baselineDatabase(context);
        update(database, context);
        List<String> history = history(database);
        assertThat(history).anyMatch(row -> row.startsWith(BASELINE + "::1.0.0-tag:"));

        update(database, context);

        assertThat(history(database)).isEqualTo(history);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldRefuseWithoutChangesWhenADatabaseIsOlderThanRc1(String context) throws Exception {
        TestDatabase database = rc1Database(context);
        execute(database, "DELETE FROM databasechangelog WHERE id = '" + RC1_LAST + "'");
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
    void shouldRefuseAFalseIdentityOfTheLastRc1ChangeSet(String field) throws Exception {
        TestDatabase database = rc1Database("prod");
        rejectDdl(database);
        // Only the identity is false.
        execute(database, "UPDATE databasechangelog SET " + field + " = 'false' WHERE id = '" + RC1_LAST + "'");

        List<String> history = history(database);

        assertThatThrownBy(() -> update(database, "prod")).hasStackTraceContaining(GUARD_REFUSAL);

        assertThat(history(database)).isEqualTo(history);
    }

    @Test
    void shouldStopWithoutRecordingTheBaselineWhenASchemaExistsWithoutHistory() throws Exception {
        TestDatabase database = emptyDatabase();
        execute(database, "CREATE TABLE workspace (id bigint PRIMARY KEY)");

        Throwable refusal = catchThrowable(() -> update(database, "prod"));
        String expected = "This database already has a schema, but no 1.0 baseline";
        assertThat(refusal).isInstanceOf(LiquibaseException.class).hasStackTraceContaining(expected);
        assertThat(new LiquibaseRefusalFailureAnalyzer().analyze(refusal))
                .extracting(FailureAnalysis::getDescription)
                .asString()
                .contains(expected);

        assertThat(query(database, "SELECT count(*)::text FROM databasechangelog"))
                .containsExactly("0");
    }

    @Test
    void shouldStopForLocalDatabaseWhenMigratingAtStartOnRc1() throws Exception {
        TestDatabase database = rc1Database("dev");

        assertThatThrownBy(() -> update(database, "dev"))
                .isInstanceOf(LiquibaseException.class)
                .hasStackTraceContaining("vp run dev:reset");
    }

    /** The databases that ran the baseline and nothing else, by context. Each is only a template. */
    private static final Map<String, TestDatabase> BASELINES = new HashMap<>();

    /** A new database that ran the baseline, copied from the one of its context, because the baseline takes seconds. */
    private static TestDatabase baselineDatabase(String context) throws Exception {
        TestDatabase template;
        synchronized (BASELINES) {
            template = BASELINES.get(context);
            if (template == null) {
                template = emptyDatabase();
                updateToBaseline(template, context);
                BASELINES.put(context, template);
            }
        }
        String copy = newName();
        execute(
                PostgreSQLTestContainer.administrator(),
                "CREATE DATABASE " + copy + " TEMPLATE " + databaseName(template));
        return new TestDatabase(
                template.jdbcUrl().replace(databaseName(template), copy), template.username(), template.password());
    }

    private static String databaseName(TestDatabase database) {
        return database.jdbcUrl().substring(database.jdbcUrl().lastIndexOf('/') + 1);
    }

    private static String newName() {
        return "baseline_" + UUID.randomUUID().toString().replace("-", "");
    }

    /** What 1.0.0-rc.1 leaves: the baseline's schema and rows, under the history rows of the old chain. */
    private static TestDatabase rc1Database(String context) throws Exception {
        TestDatabase database = baselineDatabase(context);
        execute(database, """
            DELETE FROM databasechangelog;
            INSERT INTO databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype)
            VALUES ('1793208610071-3', 'hephaestus', 'db/changelog/1793208610071_changelog.xml', now(), 1, 'EXECUTED'),
                   ('%s', 'hephaestus', '%s', now(), 2, 'EXECUTED');
            """.formatted(RC1_LAST, RC1_LAST_FILE));
        return database;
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
        return PostgreSQLTestContainer.createDatabase(newName());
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
