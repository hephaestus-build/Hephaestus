package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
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

/** Each workspace gets one row of practice settings, with the time of its catalog copy. */
@Tag("database")
class PracticeSettingsMigrationTest {
    private static final String CHANGELOG = "-feat-practice-settings.xml";

    private static final String TIMES_IN_WORKSPACES =
            "SELECT concat_ws(' ', id, practice_catalog_installed_at) FROM workspace ORDER BY id";

    private static final String TIMES =
            "SELECT concat_ws(' ', workspace_id, catalog_installed_at) FROM practice_settings ORDER BY workspace_id";

    /** The schema of the previous release. */
    private static final TestDatabase BEFORE = before();

    private static TestDatabase before() {
        var database = PostgreSQLTestContainer.createDatabase("practice_settings_before");
        PostgreSQLTestContainer.applyDatabaseRoles("practice_settings_before");
        try {
            PracticeMigrationFixture.upgradeBefore(PostgreSQLTestContainer.asOwner(database), "prod", CHANGELOG);
        } catch (Exception exception) {
            throw new IllegalStateException("The previous schema could not be installed", exception);
        }
        return database;
    }

    /** The conversion seed runs on each release an upgrade can start from: the starting schema, the last one, and this one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldKeepTheTimeOfEachSeededWorkspace(String release) throws Exception {
        TestDatabase owner;
        if (release.equals("before")) {
            owner = copy();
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
        PracticeMigrationFixture.execute(owner, seed("practice-settings.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("practice-settings.expect.sql"));
    }

    @Test
    void shouldGiveEveryKindOfWorkspaceItsRowAndGiveTheTimeBackOnARollback() throws Exception {
        var owner = copy();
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

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, TIMES)).isEqualTo(before);
        assertThat(PracticeMigrationFixture.column(owner, "SELECT DISTINCT version FROM practice_settings"))
                .containsExactly("0");
        var application = PostgreSQLTestContainer.asApplication(owner);
        assertThat(PracticeMigrationFixture.column(application, "SELECT workspace_id FROM practice_settings"))
                .as("the server reads no row without its workspace")
                .isEmpty();
        var bound = new TestDatabase(
                application.jdbcUrl() + "?options=-c%20hephaestus.owner_workspace=979702",
                application.username(),
                application.password());
        assertThat(PracticeMigrationFixture.column(bound, "SELECT workspace_id FROM practice_settings"))
                .containsExactly("979702");

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, TIMES_IN_WORKSPACES)).isEqualTo(before);
        upgrade(owner);
        assertThat(PracticeMigrationFixture.column(owner, TIMES)).isEqualTo(before);
    }

    private static void upgrade(TestDatabase owner) throws Exception {
        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static String name() {
        return "practice_settings_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static TestDatabase copy() {
        return PostgreSQLTestContainer.asOwner(TestDatabaseCleanup.copyDatabase(name(), BEFORE));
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
