package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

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

/** The instance settings become the public usage policy, and the unused table of release starts goes. */
@Tag("database")
class PublicUsagePolicyMigrationTest {
    private static final String CHANGELOG = "-refactor-public-usage-policy.xml";

    private static final String VALUES = """
            SELECT concat_ws('|', id, coalesce(public_usage_allowed::text, '-'), public_usage_withdrawn, version) FROM %s""";
    private static final String SHAPE = """
            SELECT concat_ws(' ', c.relname, a.attname, format_type(a.atttypid, a.atttypmod), a.attnotnull, a.attidentity,
                pg_get_expr(d.adbin, d.adrelid))
            FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid
            LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
            WHERE a.attnum > 0 AND NOT a.attisdropped
              AND c.oid IN (to_regclass('instance_settings'), to_regclass('release_start'))
            UNION ALL SELECT concat_ws(' ', conrelid::regclass, conname, pg_get_constraintdef(oid)) FROM pg_constraint
            WHERE contype <> 'n' AND conrelid IN (to_regclass('instance_settings'), to_regclass('release_start'))
            ORDER BY 1""";
    private static final String GONE = """
            SELECT coalesce(to_regclass('instance_settings'), to_regclass('release_start'),
                to_regclass('release_start_id_seq'))::text""";

    @Test
    void shouldKeepTheSwitchTheWithdrawalsAndTheVersionOverTheUpgradeAndBack() throws Exception {
        var database =
                before("INSERT INTO instance_settings (id, public_usage_allowed, public_usage_withdrawn, version)"
                        + " VALUES (1, TRUE, '[\"2026-04\", \"2025-10/REVIEWED_PEOPLE\"]', 7)");
        var values = read(database, VALUES.formatted("instance_settings"));
        var shape = read(database, SHAPE);

        upgrade(database);

        assertThat(read(database, VALUES.formatted("public_usage_policy")))
                .isEqualTo(values)
                .containsExactly("1|true|[\"2026-04\", \"2025-10/REVIEWED_PEOPLE\"]|7");
        assertThat(read(database, GONE)).containsOnlyNulls();

        rollback(database);

        assertThat(read(database, VALUES.formatted("instance_settings"))).isEqualTo(values);
        assertThat(read(database, SHAPE)).isEqualTo(shape);
    }

    /** Without a row, the configured default decides. */
    @Test
    void shouldAddNoChoiceForAnInstanceWithoutOne() throws Exception {
        var database = before("");

        upgrade(database);

        assertThat(read(database, VALUES.formatted("public_usage_policy"))).isEmpty();
    }

    /** An operator runs the file on the restored backup, and again after the migration. */
    @Test
    void shouldLetAnOperatorRunTheLockdownBeforeAndAfterTheMigration() throws Exception {
        String lockdown = Files.readString(Path.of("../../deploy/chart/hephaestus/files/restore-clone-lockdown.sql"));
        var database = before("INSERT INTO instance_settings (id, public_usage_allowed, version) VALUES (1, TRUE, 7)");

        PracticeMigrationFixture.execute(database, lockdown);
        upgrade(database);
        PracticeMigrationFixture.execute(database, "UPDATE silent_mode SET engaged = FALSE");
        PracticeMigrationFixture.execute(database, lockdown);

        assertThat(read(database, "SELECT engaged::text FROM silent_mode")).containsExactly("true");
        assertThat(read(database, VALUES.formatted("public_usage_policy"))).containsExactly("1|true|[]|7");
    }

    /** The schema of the release before this one. A new database starts with a row, and each test writes its own. */
    private static TestDatabase before(String insert) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "public_usage_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, "DELETE FROM instance_settings; " + insert);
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
