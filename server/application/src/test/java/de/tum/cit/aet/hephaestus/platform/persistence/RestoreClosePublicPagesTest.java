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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The file that an operator runs on a restored database closes every public page before a server starts. */
@Tag("database")
class RestoreClosePublicPagesTest {
    private static final Path FILE = Path.of("../../deploy/chart/hephaestus/files/restore-close-public-pages.sql");

    private static final String WORKSPACES = """
            SELECT concat_ws(':', id, public_activity_enabled, public_activity_search_engines,
                public_activity_contributors_without_account) FROM workspace ORDER BY id""";
    private static final String ACCOUNTS =
            "SELECT concat_ws(':', id, public_activity_visible, version) FROM account ORDER BY id";
    private static final String ANSWERS = """
            SELECT concat_ws(':', workspace_id, account_id, public_activity_seen)
            FROM membership ORDER BY workspace_id, account_id""";

    /** Where the two choices of the instance admin are stored. */
    enum Release {
        BOTH_IN_INSTANCE_SETTINGS("instance_settings", "public_activity_allowed", "instance_settings"),
        ACTIVITY_IN_ITS_OWN_TABLE("public_activity_policy", "allowed", "instance_settings"),
        USAGE_IN_ITS_OWN_TABLE("public_activity_policy", "allowed", "public_usage_policy");

        private final String table;
        private final String column;
        private final String usageTable;

        Release(String table, String column, String usageTable) {
            this.table = table;
            this.column = column;
            this.usageTable = usageTable;
        }

        TestDatabase database() throws Exception {
            var database = PostgreSQLTestContainer.createDatabase(
                    "close_public_" + UUID.randomUUID().toString().replace("-", ""));
            switch (this) {
                case BOTH_IN_INSTANCE_SETTINGS ->
                    PracticeMigrationFixture.upgradeBefore(
                            database, "prod", "-refactor-settings-workspaces-reviews.xml");
                case ACTIVITY_IN_ITS_OWN_TABLE ->
                    PracticeMigrationFixture.upgradeBefore(database, "prod", "-refactor-public-usage-policy.xml");
                case USAGE_IN_ITS_OWN_TABLE -> PostgreSQLTestContainer.migrateDatabase(database, "prod");
            }
            return database;
        }

        void choose(TestDatabase database, String allowed) {
            PracticeMigrationFixture.execute(
                    database,
                    "INSERT INTO %1$s (id, %2$s, version) VALUES (1, %3$s, 7) ON CONFLICT (id) DO UPDATE SET %2$s = %3$s, version = 7"
                            .formatted(table, column, allowed));
        }

        List<@Nullable String> choice(TestDatabase database) {
            return read(database, "SELECT %s::text FROM %s WHERE id = 1".formatted(column, table));
        }

        List<@Nullable String> version(TestDatabase database) {
            return read(database, "SELECT version::text FROM %s WHERE id = 1".formatted(table));
        }

        List<@Nullable String> usage(TestDatabase database) {
            return read(database, "SELECT public_usage_allowed::text FROM %s WHERE id = 1".formatted(usageTable));
        }

        List<@Nullable String> usageVersion(TestDatabase database) {
            return read(database, "SELECT version::text FROM %s WHERE id = 1".formatted(usageTable));
        }
    }

    @ParameterizedTest
    @EnumSource
    void shouldCloseEveryPublicPageAndAskShownPeopleAgain(Release release) throws Exception {
        var database = release.database();
        openEverything(release, database);

        close(database);

        assertThat(release.choice(database)).containsExactly("false");
        assertThat(Long.parseLong(String.valueOf(release.version(database).getFirst())))
                .as("a page that an admin loaded before the restore names an older version")
                .isGreaterThan(7);
        assertThat(read(database, WORKSPACES)).containsExactly("1:f:f:f", "2:f:f:f");
        assertThat(read(database, ACCOUNTS))
                .as("the shown person is hidden, and the person who said no is unchanged")
                .containsExactly("11:f:4", "12:f:3");
        assertThat(read(database, ANSWERS))
                .as("both workspaces ask the shown person again, and nobody asks the person who said no")
                .containsExactly("1:11:f", "1:12:t", "2:11:f");
        assertThat(release.usage(database)).containsExactly("false");
    }

    @ParameterizedTest
    @EnumSource
    void shouldChangeNothingWhenItRunsAgain(Release release) throws Exception {
        var database = release.database();
        openEverything(release, database);
        close(database);
        PracticeMigrationFixture.execute(
                database, "UPDATE membership SET public_activity_seen = TRUE WHERE account_id = 11");
        var version = release.version(database);
        var usageVersion = release.usageVersion(database);

        close(database);

        assertThat(release.choice(database)).containsExactly("false");
        assertThat(release.version(database)).isEqualTo(version);
        assertThat(release.usageVersion(database)).isEqualTo(usageVersion);
        assertThat(read(database, ACCOUNTS)).containsExactly("11:f:4", "12:f:3");
        assertThat(read(database, ANSWERS))
                .as("the person answered no after the first run")
                .containsExactly("1:11:t", "1:12:t", "2:11:t");
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreAClosedChoiceWhenNoAdminDecided(Release release) throws Exception {
        var database = release.database();
        release.choose(database, "NULL");

        close(database);

        assertThat(release.choice(database)).containsExactly("false");
        assertThat(release.usage(database)).containsExactly("false");
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreAClosedChoiceWhenTheInstanceHasNoRow(Release release) throws Exception {
        var database = release.database();
        PracticeMigrationFixture.execute(database, "DELETE FROM " + release.usageTable);
        PracticeMigrationFixture.execute(database, "DELETE FROM " + release.table);

        close(database);

        assertThat(release.choice(database)).containsExactly("false");
        assertThat(Long.parseLong(String.valueOf(release.version(database).getFirst())))
                .as("a page that an admin loaded without a row names version 0")
                .isPositive();
        assertThat(Long.parseLong(String.valueOf(release.usageVersion(database).getFirst())))
                .isPositive();
        assertThat(release.usage(database)).containsExactly("false");
    }

    /** Releases before Hephaestus in numbers have no column for its choice. */
    @Test
    void shouldCloseThePagesOfAReleaseWithoutHephaestusInNumbers() throws Exception {
        var release = Release.BOTH_IN_INSTANCE_SETTINGS;
        var database = release.database();
        openEverything(release, database);
        PracticeMigrationFixture.execute(database, "ALTER TABLE instance_settings DROP COLUMN public_usage_allowed");

        close(database);

        assertThat(release.choice(database)).containsExactly("false");
        assertThat(read(database, WORKSPACES)).containsExactly("1:f:f:f", "2:f:f:f");
    }

    @ParameterizedTest
    @ValueSource(strings = {"workspace", "account"})
    void shouldFailAndChangeNothingWhenAPageStaysOpen(String unchanged) throws Exception {
        var release = Release.USAGE_IN_ITS_OWN_TABLE;
        var database = release.database();
        openEverything(release, database);
        PracticeMigrationFixture.execute(database, """
                CREATE FUNCTION keep_row() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END';
                CREATE TRIGGER keep_row BEFORE UPDATE ON %s FOR EACH ROW EXECUTE FUNCTION keep_row()""".formatted(unchanged));

        assertThatThrownBy(() -> close(database))
                .hasMessageContaining("restore did not close the public activity pages");

        assertThat(release.choice(database)).containsExactly("true");
        assertThat(read(database, WORKSPACES)).containsExactly("1:t:t:t", "2:t:f:f");
        assertThat(read(database, ACCOUNTS)).containsExactly("11:t:3", "12:f:3");
        assertThat(release.usage(database)).containsExactly("true");
    }

    /** Person 11 shows in both workspaces, and person 12 said no in the first. */
    private static void openEverything(Release release, TestDatabase database) {
        release.choose(database, "TRUE");
        PracticeMigrationFixture.execute(database, """
                INSERT INTO %s (id, public_usage_allowed) VALUES (1, TRUE)
                ON CONFLICT (id) DO UPDATE SET public_usage_allowed = TRUE;
                INSERT INTO workspace (id, account_login, account_type, display_name, slug, status,
                    public_activity_enabled, public_activity_search_engines, public_activity_contributors_without_account)
                VALUES (1, 'first', 'ORG', 'First', 'first-team', 'ACTIVE', TRUE, TRUE, TRUE),
                    (2, 'second', 'ORG', 'Second', 'second-team', 'ACTIVE', TRUE, FALSE, FALSE);
                INSERT INTO account (id, display_name, public_activity_visible, version)
                VALUES (11, 'Shown', TRUE, 3), (12, 'Said no', FALSE, 3);
                INSERT INTO membership (workspace_id, account_id, public_activity_seen)
                VALUES (1, 11, TRUE), (2, 11, TRUE), (1, 12, TRUE)""".formatted(release.usageTable));
    }

    private static void close(TestDatabase database) throws Exception {
        PracticeMigrationFixture.execute(database, Files.readString(FILE));
    }

    private static List<@Nullable String> read(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }
}
