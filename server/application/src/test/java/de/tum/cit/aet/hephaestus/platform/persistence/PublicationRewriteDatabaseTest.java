package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.DriverManager;
import java.util.List;
import liquibase.Liquibase;
import liquibase.change.core.RawSQLChange;
import liquibase.changelog.ChangeSet;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
class PublicationRewriteDatabaseTest {
    private static final String ORIGINAL = "de.tum.cit.aet.hephaestus.original.";
    private static final String MOVED = "de.tum.cit.aet.hephaestus.moved.";

    @Test
    void shouldReplaceOnlyCompleteClassNamesWhenReplayingPublications() throws Exception {
        var database = TestDatabaseCleanup.createMigratedDatabase("publication_tokens");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/publication-rewrite.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var changelog = liquibase.getDatabaseChangeLog();
            var change = changelog.getChangeSets().getFirst();
            String old = ORIGINAL + "Batch$Requested";
            String next = MOVED + "Batch$Requested";
            String untouched = "x" + old + ".on(" + old + "More," + old + "$Child,:" + old + ")";
            String suffixes = old + "[]," + old + ":x," + next + "[]," + next + ":x";
            var before = List.of(
                    new Row(old, suffixes),
                    new Row(old, MOVED + "Handler.fixed"),
                    new Row(old, ORIGINAL + "Handler.route(" + old + ",int," + ORIGINAL + "Handler)"),
                    new Row(old, ORIGINAL + "Handler.on(" + old + "," + old + ")"),
                    new Row(old, ORIGINAL + "Handler.fixed"),
                    new Row(old + "$Child", untouched),
                    new Row(old + "More", old));
            var after = List.of(
                    new Row(next, suffixes),
                    new Row(next, MOVED + "Handler.fixed"),
                    new Row(next, MOVED + "Handler.route(" + next + ",int," + MOVED + "Handler)"),
                    new Row(next, MOVED + "Handler.on(" + next + "," + next + ")"),
                    new Row(next, ORIGINAL + "Handler.fixed"),
                    new Row(old + "$Child", untouched),
                    new Row(old + "More", next));
            for (var row : before) {
                jdbc.update("""
                        INSERT INTO event_publication
                            (id, event_type, listener_id, serialized_event, publication_date, status, completion_attempts)
                        VALUES (gen_random_uuid(), ?, ?, '{}', now(), 'FAILED', 1)
                        """, row.event(), row.listener());
            }
            // ChangeSet.execute rolls back the precondition transaction before it runs the SQL.
            connection.commit();
            assertThat(rows(jdbc)).containsExactlyInAnyOrderElementsOf(before);

            var statement = (RawSQLChange) change.getChanges().getFirst();
            String sql = statement.getSql();
            String missingHandler = sql.replace("'" + ORIGINAL + "Handler'", "'" + ORIGINAL + "Unused'");
            assertThat(missingHandler).isNotEqualTo(sql);
            for (String mutant : List.of("UPDATE event_publication SET event_type = event_type", missingHandler)) {
                statement.setSql(mutant);
                assertThat(change.execute(changelog, liquibase.getDatabase())).isEqualTo(ChangeSet.ExecType.EXECUTED);
                var actual = rows(jdbc);
                assertThat(actual).hasSize(before.size());
                assertThatThrownBy(() -> assertRewritten(actual, after)).isInstanceOf(AssertionError.class);
                change.rollback(liquibase.getDatabase());
                assertThat(rows(jdbc)).containsExactlyInAnyOrderElementsOf(before);
            }
            statement.setSql(sql);
            for (int pass = 0; pass < 2; pass++) {
                assertThat(change.execute(changelog, liquibase.getDatabase())).isEqualTo(ChangeSet.ExecType.EXECUTED);
                assertRewritten(rows(jdbc), after);
            }
            change.rollback(liquibase.getDatabase());
            assertThat(rows(jdbc)).containsExactlyInAnyOrderElementsOf(before);
        }
    }

    private record Row(String event, String listener) {}

    private static void assertRewritten(List<Row> actual, List<Row> expected) {
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }

    private static List<Row> rows(JdbcTemplate jdbc) {
        return jdbc.query(
                "SELECT event_type, listener_id FROM event_publication",
                (result, index) -> new Row(result.getString(1), result.getString(2)));
    }
}
