package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** The choice about public activity and the start of the review history keep their values in tables of their own. */
@Tag("database")
class SettingsOwnersMigrationTest {
    private static final String CHANGELOG = "-refactor-settings-workspaces-reviews.xml";
    private static final String HISTORY_START = "-fix-private-history-cut.xml";

    private static final String CHOICE =
            "SELECT concat_ws(':', id, coalesce(allowed::text, 'undecided'), version) FROM public_activity_policy";
    private static final String SINCE = "SELECT (since AT TIME ZONE 'UTC')::text FROM review_history";

    @Test
    void shouldCarryBothValuesOverAndBack() throws Exception {
        var database = databaseBefore(CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO instance_settings (id, silent_mode_engaged, public_activity_allowed, review_history_since, version)
                VALUES (1, FALSE, FALSE, '2026-12-21 08:15:30.123456+00', 7)
                ON CONFLICT (id) DO UPDATE SET silent_mode_engaged = EXCLUDED.silent_mode_engaged,
                    public_activity_allowed = EXCLUDED.public_activity_allowed,
                    review_history_since = EXCLUDED.review_history_since, version = EXCLUDED.version""");

        migrate(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));

        assertThat(read(database, CHOICE)).containsExactly("1:false:7");
        assertThat(read(database, SINCE)).containsExactly("2026-12-21 08:15:30.123456");
        assertThat(read(database, "SELECT silent_mode_engaged || ':' || version FROM instance_settings"))
                .as("the other settings stay")
                .containsExactly("false:7");

        migrate(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));

        assertThat(read(
                        database,
                        "SELECT public_activity_allowed || ':' || (review_history_since AT TIME ZONE 'UTC')"
                                + " FROM instance_settings"))
                .containsExactly("false:2026-12-21 08:15:30.123456");
    }

    @Test
    void shouldStoreNoStartAndNoChoiceForSettingsWithoutThem() throws Exception {
        var database = databaseBefore(CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO instance_settings (id, version) VALUES (1, 3)
                ON CONFLICT (id) DO UPDATE SET public_activity_allowed = NULL, review_history_since = NULL, version = 3""");

        migrate(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));

        assertThat(read(database, CHOICE)).containsExactly("1:undecided:3");
        assertThat(read(database, SINCE)).isEmpty();
    }

    @Test
    void shouldStoreNothingForAnInstanceWithoutSettings() throws Exception {
        var database = databaseBefore(CHANGELOG);
        PracticeMigrationFixture.execute(database, "DELETE FROM instance_settings");

        migrate(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));

        assertThat(read(database, CHOICE)).isEmpty();
        assertThat(read(database, SINCE)).isEmpty();
    }

    /** A backup from before the start of the review history existed takes both upgrades in one run. */
    @Test
    void shouldKeepTheStartThatTheSameUpgradeSets() throws Exception {
        var database = databaseBefore(HISTORY_START);
        insertReview(database);

        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        var start = read(database, "SELECT (review_history_since AT TIME ZONE 'UTC')::text FROM instance_settings");
        migrate(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));

        assertThat(start).hasSize(1).doesNotContainNull();
        assertThat(read(database, SINCE)).isEqualTo(start);
    }

    /** The conversion seed runs on each release an upgrade can start from: the starting schema, the last one, and this one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldKeepTheSeededSettings(String release) throws Exception {
        var database = emptyDatabase();
        switch (release) {
            case "baseline" ->
                migrate(
                        database,
                        liquibase -> liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression()));
            case "before" -> PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(database, "prod");
        }
        insertReview(database);
        PracticeMigrationFixture.execute(database, seed("settings-owners.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(database, "prod");

        PracticeMigrationFixture.execute(database, seed("settings-owners.expect.sql"));
        if (!release.equals("baseline")) {
            assertThat(read(database, SINCE)).containsExactly("2026-12-21 08:15:30.123456");
        }
    }

    private static void insertReview(TestDatabase database) throws Exception {
        try (var connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("SET session_replication_role = 'replica'");
            new SchemaRowSeeder(jdbc)
                    .insert(
                            "review",
                            Map.of(
                                    "id",
                                    UUID.randomUUID(),
                                    "kind",
                                    "ITEM",
                                    "origin",
                                    "REQUEST",
                                    "status",
                                    "RUNNING",
                                    "version_kind",
                                    "ITEM_REVISION",
                                    "audience",
                                    "PERSONAL"));
        }
    }

    private static List<@Nullable String> read(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }

    private static TestDatabase databaseBefore(String changelog) throws Exception {
        var database = emptyDatabase();
        PracticeMigrationFixture.upgradeBefore(database, "prod", changelog);
        return database;
    }

    private static TestDatabase emptyDatabase() {
        return PostgreSQLTestContainer.createDatabase(
                "settings_owners_" + UUID.randomUUID().toString().replace("-", ""));
    }

    private static String seed(String name) throws IOException {
        try (var input = Objects.requireNonNull(
                SettingsOwnersMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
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
