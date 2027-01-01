package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The file that an operator runs on a restored database closes the Statistics page before a server starts. */
@Tag("database")
class RestoreClosePublicPagesTest {
    private static final Path FILE = Path.of("../../deploy/chart/hephaestus/files/restore-close-public-pages.sql");

    private static final String ACCOUNTS =
            "SELECT concat_ws(':', id, public_activity_visible, version) FROM account ORDER BY id";

    private static final String TABLE = "public_usage_policy";

    private static void choose(TestDatabase database, String allowed) {
        PracticeDatabase.execute(database, """
                    INSERT INTO organization (id, host, name) VALUES (9, 'example.test', 'Example');
                    INSERT INTO %1$s (organization_id, public_usage_allowed, version) VALUES (9, %2$s, 7)
                    ON CONFLICT (organization_id) DO UPDATE SET public_usage_allowed = %2$s, version = 7""".formatted(TABLE, allowed));
    }

    private static List<@Nullable String> choice(TestDatabase database) {
        return read(
                database,
                "SELECT public_usage_allowed || ':' || version FROM %s ORDER BY organization_id".formatted(TABLE));
    }

    @Test
    void shouldCloseTheStatisticsPageAndHideShownPeopleOnce() throws Exception {
        var database = NativePracticeFixture.database("prod");
        openEverything(database);

        close(database);
        close(database);

        assertThat(choice(database))
                .as("a page that an admin loaded before the restore names an older version")
                .containsExactly("false:8");
        assertThat(read(database, ACCOUNTS))
                .as("the shown person is hidden, and the person who said no is unchanged")
                .containsExactly("11:f:4", "12:f:3");
    }

    @Test
    void shouldStoreAClosedChoiceWhenNoAdminDecided() throws Exception {
        var database = NativePracticeFixture.database("prod");
        choose(database, "NULL");

        close(database);

        assertThat(choice(database)).containsExactly("false:8");
    }

    @Test
    void shouldCloseOrganizationsWithAndWithoutAChoice() throws Exception {
        var database = NativePracticeFixture.database("prod");
        choose(database, "TRUE");
        PracticeDatabase.execute(database, """
                INSERT INTO organization (id, host, name) VALUES (10, 'other.test', 'Other')""");

        close(database);

        assertThat(choice(database))
                .as("a page that an admin loaded without a row names version 0")
                .containsExactly("false:8", "false:1");
    }

    @ParameterizedTest
    @CsvSource({
        "public_usage_policy, restore did not close the Statistics page",
        "account, restore did not hide the stored choices to show public activity",
    })
    void shouldFailAndChangeNothingWhenAChoiceStaysOpen(String unchanged, String message) throws Exception {
        var database = NativePracticeFixture.database("prod");
        openEverything(database);
        keepRows(database, unchanged);

        assertThatThrownBy(() -> close(database)).hasMessageContaining(message);

        assertThat(choice(database)).containsExactly("true:7");
        assertThat(read(database, ACCOUNTS)).containsExactly("11:t:3", "12:f:3");
    }

    /** Person 11 chose to show, and person 12 said no. */
    private static void openEverything(TestDatabase database) {
        choose(database, "TRUE");
        PracticeDatabase.execute(database, """
                INSERT INTO account (organization_id, id, display_name, public_activity_visible, version)
                VALUES (9, 11, 'Shown', TRUE, 3), (9, 12, 'Said no', FALSE, 3)""");
    }

    private static void keepRows(TestDatabase database, String table) {
        PracticeDatabase.execute(database, """
                CREATE FUNCTION keep_row() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END';
                CREATE TRIGGER keep_row BEFORE UPDATE ON %s FOR EACH ROW EXECUTE FUNCTION keep_row()""".formatted(table));
    }

    private static void close(TestDatabase database) throws Exception {
        PracticeDatabase.execute(database, Files.readString(FILE));
    }

    private static List<@Nullable String> read(TestDatabase database, String sql) {
        return PracticeDatabase.column(database, sql);
    }
}
