package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** The file that an operator runs on a restored database closes the Statistics page before a server starts. */
@Tag("database")
class RestoreClosePublicPagesTest {
    private static final Path FILE = Path.of("../../deploy/chart/hephaestus/files/restore-close-public-pages.sql");

    private static final String ACCOUNTS =
            "SELECT concat_ws(':', id, public_activity_visible, version) FROM account ORDER BY id";

    private static final String WORKSPACES =
            "SELECT concat_ws(':', id, public_activity_enabled) FROM workspace ORDER BY id";

    /** Where the choice of the instance admin is stored. */
    enum Release {
        IN_INSTANCE_SETTINGS("instance_settings"),
        IN_ITS_OWN_TABLE("public_usage_policy");

        private final String table;

        Release(String table) {
            this.table = table;
        }

        TestDatabase database() throws Exception {
            var database = PostgreSQLTestContainer.createDatabase(
                    "close_public_" + UUID.randomUUID().toString().replace("-", ""));
            switch (this) {
                case IN_INSTANCE_SETTINGS ->
                    PracticeMigrationFixture.upgradeBefore(database, "prod", "-refactor-public-usage-policy.xml");
                case IN_ITS_OWN_TABLE -> PostgreSQLTestContainer.migrateDatabase(database, "prod");
            }
            return database;
        }

        void choose(TestDatabase database, String allowed) {
            PracticeMigrationFixture.execute(database, """
                    INSERT INTO %1$s (id, public_usage_allowed, version) VALUES (1, %2$s, 7)
                    ON CONFLICT (id) DO UPDATE SET public_usage_allowed = %2$s, version = 7""".formatted(table, allowed));
        }

        List<@Nullable String> choice(TestDatabase database) {
            return read(
                    database, "SELECT public_usage_allowed || ':' || version FROM %s WHERE id = 1".formatted(table));
        }
    }

    @ParameterizedTest
    @EnumSource
    void shouldCloseTheStatisticsPageAndHideShownPeopleOnce(Release release) throws Exception {
        var database = release.database();
        openEverything(release, database);

        close(database);
        close(database);

        assertThat(release.choice(database))
                .as("a page that an admin loaded before the restore names an older version")
                .containsExactly("false:8");
        assertThat(read(database, ACCOUNTS))
                .as("the shown person is hidden, and the person who said no is unchanged")
                .containsExactly("11:f:4", "12:f:3");
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreAClosedChoiceWhenNoAdminDecided(Release release) throws Exception {
        var database = release.database();
        release.choose(database, "NULL");

        close(database);

        assertThat(release.choice(database)).containsExactly("false:8");
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreAClosedChoiceWhenTheInstanceHasNoRow(Release release) throws Exception {
        var database = release.database();
        PracticeMigrationFixture.execute(database, "DELETE FROM " + release.table);

        close(database);

        assertThat(release.choice(database))
                .as("a page that an admin loaded without a row names version 0")
                .hasSize(1)
                .allSatisfy(choice -> assertThat(choice).startsWith("false:").isNotEqualTo("false:0"));
    }

    /** An older release still serves the page of each workspace that publishes one. */
    @Test
    void shouldCloseThePublicActivityPagesOfAnEarlierRelease() throws Exception {
        var database = Release.IN_INSTANCE_SETTINGS.database();
        openWorkspace(database);

        close(database);
        close(database);

        assertThat(read(database, WORKSPACES)).containsExactly("1:f");
    }

    @Test
    void shouldFailAndChangeNothingWhenAPublicActivityPageStaysOpen() throws Exception {
        var database = Release.IN_INSTANCE_SETTINGS.database();
        openEverything(Release.IN_INSTANCE_SETTINGS, database);
        openWorkspace(database);
        keepRows(database, "workspace");

        assertThatThrownBy(() -> close(database))
                .hasMessageContaining("restore did not close the public activity pages");

        assertThat(Release.IN_INSTANCE_SETTINGS.choice(database)).containsExactly("true:7");
        assertThat(read(database, WORKSPACES)).containsExactly("1:t");
        assertThat(read(database, ACCOUNTS)).containsExactly("11:t:3", "12:f:3");
    }

    /** Releases before the Statistics page have no column for its choice. */
    @Test
    void shouldHideShownPeopleOfAReleaseWithoutTheStatisticsPage() throws Exception {
        var release = Release.IN_INSTANCE_SETTINGS;
        var database = release.database();
        openEverything(release, database);
        PracticeMigrationFixture.execute(database, "ALTER TABLE instance_settings DROP COLUMN public_usage_allowed");

        close(database);

        assertThat(read(database, ACCOUNTS)).containsExactly("11:f:4", "12:f:3");
    }

    @ParameterizedTest
    @CsvSource({
        "public_usage_policy, restore did not close the Statistics page",
        "account, restore did not hide the stored choices to show public activity",
    })
    void shouldFailAndChangeNothingWhenAChoiceStaysOpen(String unchanged, String message) throws Exception {
        var release = Release.IN_ITS_OWN_TABLE;
        var database = release.database();
        openEverything(release, database);
        keepRows(database, unchanged);

        assertThatThrownBy(() -> close(database)).hasMessageContaining(message);

        assertThat(release.choice(database)).containsExactly("true:7");
        assertThat(read(database, ACCOUNTS)).containsExactly("11:t:3", "12:f:3");
    }

    /** Person 11 chose to show, and person 12 said no. */
    private static void openEverything(Release release, TestDatabase database) {
        release.choose(database, "TRUE");
        PracticeMigrationFixture.execute(database, """
                INSERT INTO account (id, display_name, public_activity_visible, version)
                VALUES (11, 'Shown', TRUE, 3), (12, 'Said no', FALSE, 3)""");
    }

    private static void openWorkspace(TestDatabase database) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, account_login, account_type, display_name, slug, status, public_activity_enabled)
                VALUES (1, 'first', 'ORG', 'First', 'first-team', 'ACTIVE', TRUE)""");
    }

    private static void keepRows(TestDatabase database, String table) {
        PracticeMigrationFixture.execute(database, """
                CREATE FUNCTION keep_row() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END';
                CREATE TRIGGER keep_row BEFORE UPDATE ON %s FOR EACH ROW EXECUTE FUNCTION keep_row()""".formatted(table));
    }

    private static void close(TestDatabase database) throws Exception {
        PracticeMigrationFixture.execute(database, Files.readString(FILE));
    }

    private static List<@Nullable String> read(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }
}
