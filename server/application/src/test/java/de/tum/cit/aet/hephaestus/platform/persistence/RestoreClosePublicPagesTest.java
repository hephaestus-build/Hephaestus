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

/** The file that an operator runs on a restored database closes the Statistics page before a server starts. */
@Tag("database")
class RestoreClosePublicPagesTest {
    private static final Path FILE = Path.of("../../deploy/chart/hephaestus/files/restore-close-public-pages.sql");

    private static void open(TestDatabase database) {
        PracticeDatabase.execute(database, """
                INSERT INTO public_usage_policy (id, public_usage_allowed) VALUES (1, TRUE)
                ON CONFLICT (id) DO UPDATE SET public_usage_allowed = TRUE""");
    }

    private static List<@Nullable String> choice(TestDatabase database) {
        return read(database, "SELECT public_usage_allowed::text FROM public_usage_policy");
    }

    @Test
    void shouldCloseTheStatisticsPageAlsoWhenItRunsTwice() throws Exception {
        var database = NativePracticeFixture.database("prod");
        open(database);

        close(database);
        close(database);

        assertThat(choice(database)).containsExactly("false");
    }

    @Test
    void shouldStoreAClosedChoiceWhenNoAdminDecided() throws Exception {
        var database = NativePracticeFixture.database("prod");
        PracticeDatabase.execute(database, "DELETE FROM public_usage_policy");

        close(database);

        assertThat(choice(database)).containsExactly("false");
    }

    @Test
    void shouldFailAndChangeNothingWhenAChoiceStaysOpen() throws Exception {
        var database = NativePracticeFixture.database("prod");
        open(database);
        keepRows(database);

        assertThatThrownBy(() -> close(database)).hasMessageContaining("restore did not close the Statistics page");

        assertThat(choice(database)).containsExactly("true");
    }

    private static void keepRows(TestDatabase database) {
        PracticeDatabase.execute(database, """
                CREATE FUNCTION keep_row() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END';
                CREATE TRIGGER keep_row BEFORE UPDATE ON public_usage_policy
                    FOR EACH ROW EXECUTE FUNCTION keep_row()""");
    }

    private static void close(TestDatabase database) throws Exception {
        PracticeDatabase.execute(database, Files.readString(FILE));
    }

    private static List<@Nullable String> read(TestDatabase database, String sql) {
        return PracticeDatabase.column(database, sql);
    }
}
