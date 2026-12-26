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
import org.junit.jupiter.params.provider.ValueSource;

/** Each workspace gets one row of review settings, with both scope modes and its version. */
@Tag("database")
class ReviewSettingsMigrationTest {
    private static final String CHANGELOG = "-refactor-review-settings.xml";

    private static final String IN_WORKSPACES =
            "SELECT concat_ws(' ', id, review_scope_repositories, review_scope_people, practice_config_version) FROM workspace ORDER BY id";

    private static final String SETTINGS =
            "SELECT concat_ws(' ', workspace_id, review_scope_repositories, review_scope_people, version) FROM review_settings"
                    + " ORDER BY workspace_id";

    /** The schema before the table. */
    private static final TestDatabase BEFORE = before();

    private static TestDatabase before() {
        String name = "review_settings_before";
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        try {
            PracticeMigrationFixture.upgradeBefore(PostgreSQLTestContainer.asOwner(database), "prod", CHANGELOG);
        } catch (Exception exception) {
            throw new IllegalStateException("The previous schema could not be installed", exception);
        }
        return database;
    }

    /** The seed runs on each release an upgrade can start from: the starting schema, the last one, and this one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldKeepWhatEachSeededWorkspaceStored(String release) throws Exception {
        TestDatabase owner;
        if (release.equals("before")) {
            owner = copy(BEFORE);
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
        PracticeMigrationFixture.execute(owner, seed("review-settings.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("review-settings.expect.sql"));
    }

    @Test
    void shouldMoveTheScopeAndVersionOfEveryKindOfWorkspaceAndGiveItBackOnARollback() throws Exception {
        var owner = copy(BEFORE);
        workspaces(owner);
        var before = PracticeMigrationFixture.column(owner, IN_WORKSPACES);
        assertThat(before)
                .containsExactly(
                        "979911 ALL ALL 0",
                        "979912 SELECTED ALL 3",
                        "979913 ALL SELECTED 1",
                        "979914 SELECTED SELECTED 7",
                        "979915 ALL ALL 0");

        upgrade(owner, CHANGELOG);

        assertThat(PracticeMigrationFixture.column(owner, SETTINGS)).isEqualTo(before);
        assertThat(PracticeMigrationFixture.column(
                        PostgreSQLTestContainer.asApplication(owner), "SELECT workspace_id FROM review_settings"))
                .as("the server reads no row without its workspace")
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(
                        bound(owner, "-c%20hephaestus.owner_workspace=979913"),
                        "SELECT workspace_id FROM review_settings"))
                .containsExactly("979913");

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, IN_WORKSPACES)).isEqualTo(before);
        upgrade(owner, CHANGELOG);
        assertThat(PracticeMigrationFixture.column(owner, SETTINGS)).isEqualTo(before);
    }

    /** The rule that skips one row stands for any way in which a workspace could be left out. */
    @Test
    void shouldStopWhenAWorkspaceGotNoRow() throws Exception {
        var owner = copy(BEFORE);
        workspaces(owner);
        // Only a superuser can create an event trigger.
        var administrator = PostgreSQLTestContainer.administrator();
        PracticeMigrationFixture.execute(
                new TestDatabase(owner.jdbcUrl(), administrator.username(), administrator.password()), """
                CREATE FUNCTION public.leave_one_out() RETURNS event_trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF to_regclass('public.review_settings') IS NOT NULL THEN
                        CREATE RULE leave_one_out AS ON INSERT TO public.review_settings
                            WHERE NEW.workspace_id = 979913 DO INSTEAD NOTHING;
                    END IF;
                END $$;
                CREATE EVENT TRIGGER leave_one_out ON ddl_command_end WHEN TAG IN ('CREATE TABLE')
                    EXECUTE FUNCTION public.leave_one_out()
                """);

        assertThatThrownBy(() -> upgrade(owner, CHANGELOG))
                .hasStackTraceContaining("1 workspaces have no review settings with matching scope and version");

        assertThat(PracticeMigrationFixture.column(owner, IN_WORKSPACES)).contains("979913 ALL SELECTED 1");
    }

    /** A reader that is bound to a person, to a team or to nothing cannot bind the workspace, and still needs the two modes. */
    @Test
    void shouldReturnTheScopeUnderTheCurrentOwner() throws Exception {
        var owner = copy(BEFORE);
        workspaces(owner);
        upgrade(owner, CHANGELOG);
        PracticeMigrationFixture.execute(owner, "DELETE FROM review_settings WHERE workspace_id = 979914");

        for (String binding : List.of(
                "",
                "-c%20hephaestus.owner_account=979901",
                "-c%20hephaestus.owner_workspace=979913"
                        + "%20-c%20hephaestus.owner_team=5b0c2a52-5f0b-4a35-9d5c-1f2d3e4f5a6b",
                "-c%20hephaestus.owner_workspace=979913")) {
            assertThat(PracticeMigrationFixture.column(bound(owner, binding), scopeOf(979913)))
                    .as("bound with '%s'", binding)
                    .containsExactly("ALL SELECTED");
        }
        var unbound = bound(owner, "");
        assertThat(PracticeMigrationFixture.column(unbound, scopeOf(979912))).containsExactly("SELECTED ALL");
        assertThat(PracticeMigrationFixture.column(unbound, scopeOf(979999)))
                .as("a workspace that is gone")
                .isEmpty();
        assertThatThrownBy(() -> PracticeMigrationFixture.column(unbound, scopeOf(979914)))
                .hasStackTraceContaining("workspace 979914 has no review settings");
        assertThatThrownBy(() -> PracticeMigrationFixture.column(
                        bound(owner, "-c%20hephaestus.owner_workspace=979913"), scopeOf(979912)))
                .hasStackTraceContaining("another workspace is bound");
    }

    private static String scopeOf(long workspaceId) {
        return "SELECT concat_ws(' ', repositories, people) FROM workspace_review_scope(" + workspaceId + ")";
    }

    private static void workspaces(TestDatabase owner) {
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO account (id, display_name) VALUES (979901, 'Owner of a personal space');
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status, kind,
                                       personal_account_id, review_scope_repositories, review_scope_people, practice_config_version,
                                       practice_cooldown_minutes)
                VALUES (979911, 'never', 'Never', 'never', 'ORG', 'ACTIVE', 'TEAM', NULL, 'ALL','ALL', 0, NULL),
                       (979912, 'resumed', 'Resumed', 'resumed', 'ORG', 'SUSPENDED', 'TEAM', NULL, 'SELECTED','ALL', 3, 60),
                       (979913, 'paused', 'Paused', 'paused', 'ORG', 'ACTIVE', 'TEAM', NULL, 'ALL','SELECTED', 1, 0),
                       (979914, 'purged', 'Purged', 'purged', 'ORG', 'PURGED', 'TEAM', NULL, 'SELECTED','SELECTED', 7, NULL),
                       (979915, 'me--abcdefghijklmnop', 'Personal space', 'me--abcdefghijklmnop', 'USER', 'ACTIVE',
                        'PERSONAL', 979901, 'ALL','ALL', 0, NULL)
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
        return "review_settings_" + UUID.randomUUID().toString().replace("-", "");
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
                ReviewSettingsMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
