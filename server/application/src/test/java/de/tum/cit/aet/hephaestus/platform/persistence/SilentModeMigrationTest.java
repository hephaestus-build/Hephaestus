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
import org.junit.jupiter.params.provider.EnumSource;

/** Silent mode moves from the instance settings to a table of its own, and a restore turns it on in both. */
@Tag("database")
class SilentModeMigrationTest {
    private static final String CHANGELOG = "-refactor-silent-mode-delivery.xml";

    private static final String BEFORE = """
            SELECT concat_ws(':', silent_mode_engaged, coalesce(silent_mode_reason, '-'),
                coalesce((silent_mode_changed_at AT TIME ZONE 'UTC')::text, '-'),
                coalesce(silent_mode_changed_by_account_id::text, '-')) FROM instance_settings""";
    private static final String AFTER = """
            SELECT concat_ws(':', engaged, coalesce(reason, '-'), coalesce((changed_at AT TIME ZONE 'UTC')::text, '-'),
                coalesce(changed_by_account_id::text, '-')) FROM silent_mode""";
    private static final String COLUMNS = """
            SELECT concat_ws(' ', column_name, data_type, character_maximum_length, datetime_precision, is_nullable, column_default)
            FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'instance_settings'
            UNION ALL SELECT concat_ws(' ', conname, pg_get_constraintdef(oid)) FROM pg_constraint
            WHERE conrelid = 'instance_settings'::regclass ORDER BY 1""";

    @ParameterizedTest
    @CsvSource({
        "TRUE, 'Incident', '2026-12-22 11:15:30.123456', 971801",
        "FALSE, , '2026-12-22 11:15:30.123456', 971801",
        "TRUE, , , ",
    })
    void shouldKeepEveryValueOverTheUpgradeAndBack(
            boolean engaged, @Nullable String reason, @Nullable String changedAt, @Nullable Long changedBy)
            throws Exception {
        var database = before();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO account (id, display_name) VALUES (971801, 'Admin');
                INSERT INTO instance_settings (id, silent_mode_engaged, silent_mode_reason, silent_mode_changed_at,
                    silent_mode_changed_by_account_id, version, operator_name)
                VALUES (1, %s, %s, %s, %s, 7, 'Operator')
                """.formatted(
                        engaged, literal(reason), changedAt == null ? "NULL" : literal(changedAt + "+00"), changedBy));
        var values = read(database, BEFORE);
        var columns = read(database, COLUMNS);

        upgrade(database);

        assertThat(read(database, AFTER)).isEqualTo(values);
        assertThat(read(database, "SELECT revision::text FROM silent_mode")).doesNotContainNull();
        assertThat(read(database, "SELECT operator_name || ':' || version FROM instance_settings"))
                .containsExactly("Operator:7");

        migrate(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));

        assertThat(read(database, BEFORE)).isEqualTo(values);
        assertThat(read(database, COLUMNS)).isEqualTo(columns);
        assertThat(read(database, "SELECT version FROM instance_settings")).containsExactly("7");
    }

    @Test
    void shouldStoreNoRowForAnInstanceWithoutSettings() throws Exception {
        var database = before();

        upgrade(database);
        assertThat(read(database, AFTER)).isEmpty();

        migrate(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));
        assertThat(read(database, BEFORE)).isEmpty();
    }

    @Test
    void shouldRenameTheStoreInAnOpenRequestAndKeepAFinishedExport() throws Exception {
        var database = before();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                VALUES (971801, 'silent-mode', 'Silent mode', 'silent-mode', 'ORG', 'ACTIVE');
                INSERT INTO account (id, display_name) VALUES (971801, 'Person');
                INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id)
                VALUES ('00000000-0000-4000-8000-000000971800', now(), now(), 971801, 971801);
                INSERT INTO person_data_request (id, state, created_at, expires_at, version, counts_json, completed_json,
                    selections_json)
                VALUES ('00000000-0000-4000-8000-000000971801', 'ERASING', now(), now() + interval '1 day', 0,
                    '{"instance_settings":1,"identity":1}', '{"instance_settings":{"count":1}}',
                    '{"instance_settings":{"rows":[{"columns":{"id":"1"}}]},"identity":{"rows":[]},
                      "conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":971801}}]}}'),
                   ('00000000-0000-4000-8000-000000971802', 'PREVIEW', now(), now() + interval '1 day', 0, '{}', '{}', NULL)
                """);
        // An erasure expires the ready exports of its people when it commits, so this export is ready after it.
        PracticeMigrationFixture.execute(database, """
                WITH fence AS MATERIALIZED (
                    SELECT pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext('971801') & 63) AS taken)
                INSERT INTO account_export (account_id, status, expires_at, payload)
                SELECT 971801, 'READY', now() + interval '1 day', convert_to('{}', 'UTF8') FROM fence
                """);
        String exports = "SELECT status FROM account_export";
        String requests = """
                SELECT concat_ws(' ', counts_json::jsonb, completed_json::jsonb, selections_json::jsonb)
                FROM person_data_request ORDER BY id""";
        var old = read(database, requests);

        upgrade(database);

        assertThat(read(database, requests)).containsExactly("""
                {"identity": 1, "silent_mode": 1} {"silent_mode": {"count": 1}} \
                {"identity": {"rows": []}, "silent_mode": {"rows": [{"columns": {"id": "1"}}]}, \
                "conversation_entry_tool_result_copy": {"rows": [{"columns": {"workspace_id": 971801}}]}}""", "{} {}");
        assertThat(read(database, exports)).containsExactly("READY");

        migrate(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));
        assertThat(read(database, requests)).isEqualTo(old);
        assertThat(read(database, exports)).containsExactly("READY");
    }

    /** What an operator runs on a restored database, before and after the upgrade. */
    enum RestoreStep {
        LOCKDOWN_FILE {
            @Override
            String sql() throws Exception {
                return Files.readString(Path.of("../../deploy/chart/hephaestus/files/restore-clone-lockdown.sql"));
            }
        },
        STEP_OF_THE_GUIDE {
            @Override
            String sql() throws Exception {
                String guide = Files.readString(Path.of("../../docs/admin/backup-restore.mdx"));
                int step = guide.indexOf("5. Turn on silent mode in the restored database");
                int start = guide.indexOf("<<'SQL'\n", step) + "<<'SQL'\n".length();
                return guide.substring(start, guide.indexOf("\n   SQL\n", start));
            }
        };

        abstract String sql() throws Exception;
    }

    @ParameterizedTest
    @EnumSource
    void shouldTurnSilentModeOnBeforeAndAfterTheUpgrade(RestoreStep step) throws Exception {
        var database = before();
        PracticeMigrationFixture.execute(
                database, "INSERT INTO instance_settings (id, silent_mode_engaged) VALUES (1, FALSE)");

        PracticeMigrationFixture.execute(database, step.sql());
        assertThat(read(database, "SELECT silent_mode_engaged FROM instance_settings"))
                .containsExactly("t");
        upgrade(database);
        PracticeMigrationFixture.execute(database, "UPDATE silent_mode SET engaged = FALSE");
        var revision = read(database, "SELECT revision::text FROM silent_mode");
        PracticeMigrationFixture.execute(database, step.sql());

        assertThat(read(database, "SELECT engaged FROM silent_mode")).containsExactly("t");
        assertThat(read(database, "SELECT revision::text FROM silent_mode"))
                .as("a page from before the restore cannot turn silent mode off")
                .isNotEqualTo(revision);
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreSilentModeOnWhenNoRowExists(RestoreStep step) throws Exception {
        var database = before();
        PracticeMigrationFixture.execute(database, step.sql());
        assertThat(read(database, "SELECT silent_mode_engaged FROM instance_settings"))
                .containsExactly("t");

        upgrade(database);
        PracticeMigrationFixture.execute(database, "DELETE FROM silent_mode");
        PracticeMigrationFixture.execute(database, step.sql());

        assertThat(read(database, "SELECT engaged FROM silent_mode")).containsExactly("t");
    }

    /** The lockdown file of an earlier release starts with this statement. It must not look as if it worked. */
    @Test
    void shouldRefuseTheLockdownFileOfAnEarlierReleaseAfterTheUpgrade() throws Exception {
        var database = before();
        upgrade(database);

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
                BEGIN;

                INSERT INTO instance_settings (id, silent_mode_engaged, version)
                VALUES (1, TRUE, 0)
                ON CONFLICT (id) DO NOTHING;
                """))
                .hasStackTraceContaining("silent_mode_engaged");
    }

    /** The schema of the previous release, without instance settings. */
    private static TestDatabase before() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "silent_mode_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        // A new database starts with a row. Each test writes the one that it needs.
        PracticeMigrationFixture.execute(database, "DELETE FROM instance_settings");
        return database;
    }

    private static void upgrade(TestDatabase database) throws Exception {
        migrate(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
    }

    private static String literal(@Nullable String text) {
        return text == null ? "NULL" : "'" + text + "'";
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
