package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Each workspace gets one row of practice settings: first with the time of its catalog copy, then with its mode. */
@Tag("database")
class PracticeSettingsMigrationTest {
    private static final String CHANGELOG = "-feat-practice-settings.xml";

    private static final String TIMES_IN_WORKSPACES =
            "SELECT concat_ws(' ', id, practice_catalog_installed_at) FROM workspace ORDER BY id";

    private static final String TIMES =
            "SELECT concat_ws(' ', workspace_id, catalog_installed_at) FROM practice_settings ORDER BY workspace_id";

    private static final String MODE_CHANGELOG = "-feat-practice-settings-mode.xml";

    private static final String MODES_IN_WORKSPACES =
            "SELECT concat_ws(' ', id, coalesce(practice_default_feedback_mode,"
                    + " 'unset'), work_copy_enabled) FROM workspace ORDER BY id";

    private static final String MODES = "SELECT concat_ws(' ', workspace_id, coalesce(default_feedback_mode, 'unset'),"
            + " work_copy_enabled) FROM practice_settings ORDER BY workspace_id";

    /** The schema before the table. */
    private static final TestDatabase BEFORE = before("practice_settings_before", CHANGELOG);

    /** The schema with the table, and with the mode still in {@code workspace}. */
    private static final TestDatabase BEFORE_MODE = before("practice_settings_before_mode", MODE_CHANGELOG);

    private static TestDatabase before(String name, String changelog) {
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        try {
            PracticeMigrationFixture.upgradeBefore(PostgreSQLTestContainer.asOwner(database), "prod", changelog);
        } catch (Exception exception) {
            throw new IllegalStateException("The previous schema could not be installed", exception);
        }
        return database;
    }

    /** A conversion seed runs on each release an upgrade can start from: the starting schema, the last one, and this one. */
    @ParameterizedTest
    @CsvSource({
        "practice-settings, baseline",
        "practice-settings, before",
        "practice-settings, before-mode",
        "practice-settings, after",
        "practice-settings-mode, baseline",
        "practice-settings-mode, before",
        "practice-settings-mode, before-mode",
        "practice-settings-mode, after"
    })
    void shouldKeepWhatEachSeededWorkspaceStored(String conversion, String release) throws Exception {
        TestDatabase owner;
        if (release.startsWith("before")) {
            owner = copy(release.equals("before") ? BEFORE : BEFORE_MODE);
        } else {
            String name = name();
            var database = PostgreSQLTestContainer.createDatabase(name);
            PostgreSQLTestContainer.applyDatabaseRoles(name);
            owner = PostgreSQLTestContainer.asOwner(database);
            if (release.equals("baseline")) {
                try (var liquibase = liquibase(owner)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            } else {
                PostgreSQLTestContainer.migrateDatabase(owner, "prod");
            }
        }
        PracticeMigrationFixture.execute(owner, seed(conversion + ".seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed(conversion + ".expect.sql"));
    }

    @Test
    void shouldGiveEveryKindOfWorkspaceItsRowAndGiveTheTimeBackOnARollback() throws Exception {
        var owner = copy(BEFORE);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO account (id, display_name) VALUES (979701, 'Owner of a personal space');
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status, kind,
                                       personal_account_id, practice_catalog_installed_at)
                VALUES (979701, 'copied', 'Copied', 'copied', 'ORG', 'ACTIVE', 'TEAM', NULL,
                        '2026-11-03 08:15:30.123456+00'),
                       (979702, 'no-copy', 'No copy', 'no-copy', 'ORG', 'ACTIVE', 'TEAM', NULL, NULL),
                       (979703, 'suspended', 'Suspended', 'suspended', 'ORG', 'SUSPENDED', 'TEAM', NULL, NULL),
                       (979704, 'purged', 'Purged', 'purged', 'ORG', 'PURGED', 'TEAM', NULL, '2026-10-01 12:00:00+00'),
                       (979705, 'me--abcdefghijklmnop', 'Personal space', 'me--abcdefghijklmnop', 'USER', 'ACTIVE',
                        'PERSONAL', 979701, NULL)
                """);
        var before = PracticeMigrationFixture.column(owner, TIMES_IN_WORKSPACES);
        assertThat(before).hasSize(5).contains("979702", "979705");

        upgrade(owner, CHANGELOG);

        assertThat(PracticeMigrationFixture.column(owner, TIMES)).isEqualTo(before);
        assertThat(PracticeMigrationFixture.column(owner, "SELECT DISTINCT version FROM practice_settings"))
                .containsExactly("0");
        var application = PostgreSQLTestContainer.asApplication(owner);
        assertThat(PracticeMigrationFixture.column(application, "SELECT workspace_id FROM practice_settings"))
                .as("the server reads no row without its workspace")
                .isEmpty();
        var bound = bound(owner, "-c%20hephaestus.owner_workspace=979702");
        assertThat(PracticeMigrationFixture.column(bound, "SELECT workspace_id FROM practice_settings"))
                .containsExactly("979702");

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, TIMES_IN_WORKSPACES)).isEqualTo(before);
        upgrade(owner, CHANGELOG);
        assertThat(PracticeMigrationFixture.column(owner, TIMES)).isEqualTo(before);
    }

    @Test
    void shouldMoveTheModeOfEveryKindOfWorkspaceAndGiveItBackOnARollback() throws Exception {
        var owner = copy(BEFORE_MODE);
        workspacesWithModes(owner);
        var before = PracticeMigrationFixture.column(owner, MODES_IN_WORKSPACES);
        assertThat(before)
                .containsExactly(
                        "979711 unset f",
                        "979712 unset t",
                        "979713 OFF f",
                        "979714 ON_REQUEST f",
                        "979715 AUTOMATIC t");

        upgrade(owner, MODE_CHANGELOG);

        assertThat(PracticeMigrationFixture.column(owner, MODES)).isEqualTo(before);

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", MODE_CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, MODES_IN_WORKSPACES)).isEqualTo(before);
        upgrade(owner, MODE_CHANGELOG);
        assertThat(PracticeMigrationFixture.column(owner, MODES)).isEqualTo(before);
    }

    @Test
    void shouldStopWhenAWorkspaceHasNoRowForItsMode() throws Exception {
        var owner = copy(BEFORE_MODE);
        workspacesWithModes(owner);
        PracticeMigrationFixture.execute(owner, "DELETE FROM practice_settings WHERE workspace_id = 979713");

        assertThatThrownBy(() -> upgrade(owner, MODE_CHANGELOG))
                .hasStackTraceContaining("1 workspaces have no practice settings with their default feedback mode");

        assertThat(PracticeMigrationFixture.column(owner, MODES_IN_WORKSPACES)).contains("979713 OFF f");
    }

    /** A reader that is bound to a person, to a team or to nothing cannot bind the workspace, and still gets the mode. */
    @Test
    void shouldAnswerTheStoredModeOfOneWorkspaceWhateverElseIsBound() throws Exception {
        var owner = copy(BEFORE_MODE);
        workspacesWithModes(owner);
        upgrade(owner, MODE_CHANGELOG);
        PracticeMigrationFixture.execute(owner, "DELETE FROM practice_settings WHERE workspace_id = 979714");

        for (String binding : List.of(
                "",
                "-c%20hephaestus.owner_account=979701",
                "-c%20hephaestus.owner_workspace=979712"
                        + "%20-c%20hephaestus.owner_team=5b0c2a52-5f0b-4a35-9d5c-1f2d3e4f5a6b",
                "-c%20hephaestus.owner_workspace=979712")) {
            assertThat(PracticeMigrationFixture.column(bound(owner, binding), defaultsOf(979712)))
                    .as("bound with '%s'", binding)
                    .containsExactly("unset t");
        }
        var unbound = bound(owner, "");
        assertThat(PracticeMigrationFixture.column(unbound, defaultsOf(979713))).containsExactly("OFF f");
        assertThat(PracticeMigrationFixture.column(unbound, defaultsOf(979799)))
                .as("a workspace that is gone")
                .isEmpty();
        assertThatThrownBy(() -> PracticeMigrationFixture.column(unbound, defaultsOf(979714)))
                .hasStackTraceContaining("workspace 979714 has no practice settings");
        assertThatThrownBy(() -> PracticeMigrationFixture.column(
                        bound(owner, "-c%20hephaestus.owner_workspace=979712"), defaultsOf(979713)))
                .hasStackTraceContaining("another workspace is bound");
    }

    private static String defaultsOf(long workspaceId) {
        return "SELECT concat_ws(' ', coalesce(stored_mode, 'unset'), stored_work_copy)"
                + " FROM workspace_feedback_defaults(" + workspaceId + ")";
    }

    private static void workspacesWithModes(TestDatabase owner) {
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO account (id, display_name) VALUES (979701, 'Owner of a personal space');
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status, kind,
                                       personal_account_id, practice_default_feedback_mode, work_copy_enabled)
                VALUES (979711, 'unset', 'Unset', 'unset', 'ORG', 'ACTIVE', 'TEAM', NULL, NULL, false),
                       (979712, 'suspended', 'Suspended', 'suspended', 'ORG', 'SUSPENDED', 'TEAM', NULL, NULL, true),
                       (979713, 'purged', 'Purged', 'purged', 'ORG', 'PURGED', 'TEAM', NULL, 'OFF', false),
                       (979714, 'on-request', 'On request', 'on-request', 'ORG', 'ACTIVE', 'TEAM', NULL,
                        'ON_REQUEST', false),
                       (979715, 'me--abcdefghijklmnop', 'Personal space', 'me--abcdefghijklmnop', 'USER', 'ACTIVE',
                        'PERSONAL', 979701, 'AUTOMATIC', true);
                INSERT INTO practice_settings (workspace_id, version) SELECT id, 0 FROM workspace
                """);
    }

    /** The application role with the options that bind its session. */
    private static TestDatabase bound(TestDatabase owner, String options) {
        var application = PostgreSQLTestContainer.asApplication(owner);
        return new TestDatabase(
                application.jdbcUrl() + (options.isEmpty() ? "" : "?options=" + options),
                application.username(),
                application.password());
    }

    private static void upgrade(TestDatabase owner, String changelog) throws Exception {
        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", changelog);
        }
    }

    private static String name() {
        return "practice_settings_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static TestDatabase copy(TestDatabase before) {
        return PostgreSQLTestContainer.asOwner(TestDatabaseCleanup.copyDatabase(name(), before));
    }

    private static Liquibase liquibase(TestDatabase owner) throws Exception {
        var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String seed(String name) throws Exception {
        try (var input = Objects.requireNonNull(
                PracticeSettingsMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
