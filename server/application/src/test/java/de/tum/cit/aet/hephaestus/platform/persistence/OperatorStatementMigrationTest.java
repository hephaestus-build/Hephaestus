package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The operator statement and the last restore leave the instance settings, each for a table of its own. */
@Tag("database")
class OperatorStatementMigrationTest {
    private static final String CHANGELOG = "-refactor-operator-statement-accounts.xml";

    private static final String SETTINGS = """
            SELECT concat_ws('|', coalesce(operator_name, '-'), coalesce(operator_statement_url, '-'), operator_not_employer,
                coalesce(support_resources, '-'), coalesce((restored_at AT TIME ZONE 'UTC')::text, '-'),
                coalesce((restore_point AT TIME ZONE 'UTC')::text, '-'), public_usage_allowed, public_usage_withdrawn, version)
            FROM instance_settings""";
    private static final String STATEMENT = """
            SELECT concat_ws('|', name, statement_url, not_employer, support_resources) FROM operator_statement""";
    private static final String RESTORE = """
            SELECT concat_ws('|', restored_at AT TIME ZONE 'UTC', restore_point AT TIME ZONE 'UTC') FROM database_restore""";
    private static final String SHAPE = """
            SELECT concat_ws(' ', column_name, data_type, character_maximum_length, datetime_precision, is_nullable, column_default)
            FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'instance_settings'
            UNION ALL SELECT concat_ws(' ', conname, pg_get_constraintdef(oid)) FROM pg_constraint
            WHERE conrelid = 'instance_settings'::regclass
            UNION ALL SELECT col_description('restore_barrier'::regclass, attnum) FROM pg_attribute
            WHERE attrelid = 'restore_barrier'::regclass AND attname = 'raised_for_restore_point' ORDER BY 1""";

    private static final String WHOLE_STATEMENT = """
            operator_name = 'University', operator_statement_url = 'https://example.org/operator',
            operator_not_employer = TRUE, support_resources = E'Counselling\\nhttps://example.org/help'""";
    private static final String WHOLE_RESTORE =
            "restored_at = '2026-12-20 09:15:30.123+00', restore_point = '2026-12-20 07:00:00.123456+00'";

    @Test
    void shouldKeepEveryValueOverTheUpgradeAndBack() throws Exception {
        var database = before(WHOLE_STATEMENT + ", " + WHOLE_RESTORE);
        var values = read(database, SETTINGS);
        var shape = read(database, SHAPE);

        upgrade(database);

        assertThat(read(database, STATEMENT))
                .containsExactly("University|https://example.org/operator|t|Counselling\nhttps://example.org/help");
        assertThat(read(database, RESTORE)).containsExactly("2026-12-20 09:15:30.123|2026-12-20 07:00:00.123456");
        assertThat(
                        read(
                                database,
                                "SELECT concat_ws('|', public_usage_allowed, public_usage_withdrawn, version) FROM instance_settings"))
                .containsExactly("t|[\"2026-04\"]|7");

        rollback(database);

        assertThat(read(database, SETTINGS)).isEqualTo(values);
        assertThat(read(database, SHAPE)).isEqualTo(shape);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "operator_name = 'University'; University|f",
                "operator_statement_url = 'https://example.org'; https://example.org|f",
                "support_resources = 'Help'; f|Help",
            })
    void shouldKeepAStatementOfOneValueAndNoRestore(String values, String statement) throws Exception {
        var database = before(values);

        upgrade(database);

        assertThat(read(database, STATEMENT)).containsExactly(statement);
        assertThat(read(database, RESTORE)).isEmpty();
    }

    @Test
    void shouldKeepARestoreWithoutAStatement() throws Exception {
        var database = before(WHOLE_RESTORE);
        var values = read(database, SETTINGS);

        upgrade(database);
        assertThat(read(database, STATEMENT)).isEmpty();
        assertThat(read(database, RESTORE)).hasSize(1);

        rollback(database);
        assertThat(read(database, SETTINGS)).isEqualTo(values);
    }

    @Test
    void shouldStoreNoRowForAnInstanceWithoutSettings() throws Exception {
        var database = before(null);

        upgrade(database);
        assertThat(read(database, STATEMENT)).isEmpty();
        assertThat(read(database, RESTORE)).isEmpty();

        rollback(database);
        assertThat(read(database, SETTINGS)).isEmpty();
    }

    /** A new release can store a statement although no admin saved another setting. */
    @Test
    void shouldRollBackAStatementAndARestoreWithoutASettingsRow() throws Exception {
        var database = before(null);
        upgrade(database);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO operator_statement (id, name) VALUES (1, 'University');
                INSERT INTO database_restore (id, restored_at, restore_point)
                VALUES (1, '2026-12-20 09:15:30.123+00', '2026-12-20 07:00:00.123456+00')""");

        rollback(database);

        assertThat(read(database, SETTINGS))
                .containsExactly("University|-|f|-|2026-12-20 09:15:30.123|2026-12-20 07:00:00.123456|[]|0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"restored_at", "restore_point"})
    void shouldStopAndChangeNothingForHalfARestore(String onlyTime) throws Exception {
        var database = before(WHOLE_STATEMENT + ", " + onlyTime + " = '2026-12-20 07:00:00+00'");
        var values = read(database, SETTINGS);

        assertThatThrownBy(() -> upgrade(database)).hasStackTraceContaining("null value in column");

        assertThat(read(database, SETTINGS)).isEqualTo(values);
        assertThat(read(database, "SELECT to_regclass('operator_statement')::text"))
                .containsOnlyNulls();
    }

    @ParameterizedTest
    @ValueSource(strings = {"restore-clone-lockdown.sql", "restore-close-public-pages.sql"})
    void shouldLeaveTheStatementAloneWhenAnOperatorRunsARestoreFile(String file) throws Exception {
        String sql = Files.readString(Path.of("../../deploy/chart/hephaestus/files", file));
        var database = before(WHOLE_STATEMENT + ", " + WHOLE_RESTORE);

        PracticeMigrationFixture.execute(database, sql);
        upgrade(database);
        var statement = read(database, STATEMENT);
        var restore = read(database, RESTORE);
        PracticeMigrationFixture.execute(database, sql);

        assertThat(statement).hasSize(1);
        assertThat(restore).hasSize(1);
        assertThat(read(database, STATEMENT)).isEqualTo(statement);
        assertThat(read(database, RESTORE)).isEqualTo(restore);
    }

    /** The schema of the previous release, with these values in its settings row, or without a row. */
    private static TestDatabase before(@Nullable String values) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "operator_statement_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        // A new database starts with a row. Each test writes the one that it needs.
        PracticeMigrationFixture.execute(database, "DELETE FROM instance_settings");
        if (values != null) {
            PracticeMigrationFixture.execute(database, """
                    INSERT INTO instance_settings (id, public_usage_allowed, public_usage_withdrawn, version)
                    VALUES (1, TRUE, '["2026-04"]', 7);
                    UPDATE instance_settings SET %s""".formatted(values));
        }
        return database;
    }

    private static void upgrade(TestDatabase database) throws Exception {
        migrate(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
    }

    private static void rollback(TestDatabase database) throws Exception {
        migrate(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));
    }

    private static List<@Nullable String> read(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }

    private interface Step {
        void on(Liquibase liquibase) throws LiquibaseException;
    }

    private static void migrate(TestDatabase database, Step step) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            step.on(liquibase);
        }
    }
}
