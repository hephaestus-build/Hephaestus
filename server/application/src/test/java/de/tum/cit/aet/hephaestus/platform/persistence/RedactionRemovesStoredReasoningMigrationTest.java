package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * The change set removes the thinking blocks of every assistant message in each conversation tree that holds a redacted
 * or an edited entry, also on a rerun, and leaves every other message and every other tree as it was. A rollback stops and names the
 * backup.
 */
@Tag("database")
class RedactionRemovesStoredReasoningMigrationTest {
    private static final TestDatabase DATABASE =
            PostgreSQLTestContainer.createDatabase("redaction_removes_stored_reasoning");

    @Test
    void shouldRemoveTheReasoningOfEveryTreeWithARedactedEntryWhenTheChangelogRunsAgain() throws Exception {
        try (Connection connection =
                        DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TABLE conversation (id uuid PRIMARY KEY, parent_conversation_id uuid);
                    CREATE TABLE conversation_entry (
                        id uuid PRIMARY KEY, conversation_id uuid NOT NULL, redacted_at timestamptz,
                        edited_at timestamptz, payload jsonb
                    );
                    INSERT INTO conversation (id, parent_conversation_id) VALUES
                        ('00000000-0000-0000-0000-0000000000a0', NULL),
                        ('00000000-0000-0000-0000-0000000000a1', '00000000-0000-0000-0000-0000000000a0'),
                        ('00000000-0000-0000-0000-0000000000b0', NULL),
                        ('00000000-0000-0000-0000-0000000000c0', NULL);
                    INSERT INTO conversation_entry (id, conversation_id, redacted_at, payload) VALUES
                        ('00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-0000000000a1',
                         '2026-12-01T10:00:00Z', NULL),
                        ('00000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-0000000000a0', NULL,
                         '{"message":{"role":"assistant","content":[
                             {"type":"thinking","thinking":"It said: erased words."},{"type":"text","text":"Done."}]}}'),
                        ('00000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-0000000000a1', NULL,
                         '{"message":{"role":"assistant","content":[{"type":"thinking","thinking":"Only this."},
                             {"type":"toolCall","id":"call-1","name":"search","thoughtSignature":"sealed"}]}}'),
                        ('00000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-0000000000a0', NULL,
                         '{"message":{"role":"toolResult","content":[{"type":"text","text":"A result."}]}}'),
                        ('00000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-0000000000a0', NULL,
                         '{"message":{"role":"assistant","content":"A plain answer."}}'),
                        ('00000000-0000-0000-0000-000000000006', '00000000-0000-0000-0000-0000000000b0', NULL,
                         '{"message":{"role":"assistant","content":[
                             {"type":"thinking","thinking":"Another tree."},{"type":"text","text":"Kept."}]}}');
                    INSERT INTO conversation_entry (id, conversation_id, edited_at, payload) VALUES
                        ('00000000-0000-0000-0000-000000000007', '00000000-0000-0000-0000-0000000000c0',
                         '2026-12-01T10:00:00Z', '{"message":{"role":"user","content":"The new wording."}}'),
                        ('00000000-0000-0000-0000-000000000008', '00000000-0000-0000-0000-0000000000c0', NULL,
                         '{"message":{"role":"assistant","content":[
                             {"type":"thinking","thinking":"The old wording."},{"type":"text","text":"Edited."}]}}');
                    """);
            connection.commit();

            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (Liquibase liquibase = new Liquibase(changelog(), new ClassLoaderResourceAccessor(), database)) {
                var contexts = new Contexts("prod");
                var labels = new LabelExpression();
                liquibase.update(contexts, labels);
                // Liquibase commits a change set before its history row, so a stopped run applies it again.
                statement.execute("DELETE FROM databasechangelog");
                connection.commit();
                liquibase.update(contexts, labels);

                assertThat(content(connection, 2)).isEqualTo("[{\"text\": \"Done.\", \"type\": \"text\"}]");
                assertThat(content(connection, 3))
                        .isEqualTo("[{\"id\": \"call-1\", \"name\": \"search\", \"type\": \"toolCall\"}]");
                assertThat(content(connection, 4)).isEqualTo("[{\"text\": \"A result.\", \"type\": \"text\"}]");
                assertThat(content(connection, 5)).isEqualTo("\"A plain answer.\"");
                assertThat(content(connection, 6)).contains("Another tree.", "Kept.");
                assertThat(content(connection, 8)).isEqualTo("[{\"text\": \"Edited.\", \"type\": \"text\"}]");

                assertThatThrownBy(() -> liquibase.rollback(1, contexts, labels))
                        .hasStackTraceContaining("Restore the backup taken before this upgrade");
            }
        }
    }

    /** The change set's file, found by its slug: a reorder renames the timestamp. */
    private static String changelog() throws IOException {
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-fix-redaction-removes-stored-reasoning.xml");
        assertThat(files).hasSize(1);
        return "db/changelog/next/" + Objects.requireNonNull(files[0].getFilename());
    }

    private static String content(Connection connection, int entry) throws SQLException {
        try (var select = connection.prepareStatement(
                "SELECT payload -> 'message' -> 'content' FROM conversation_entry WHERE id = ?::uuid")) {
            select.setString(1, "00000000-0000-0000-0000-00000000000" + entry);
            try (var rows = select.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getString(1);
            }
        }
    }
}
