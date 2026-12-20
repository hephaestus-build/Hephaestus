package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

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
 * The change set advances the scope epoch of each main conversation whose tree holds a Slack entry, so the model output
 * that Slack turns stored while they read the whole conversation is no longer replayed. Every other conversation keeps
 * its epoch.
 */
@Tag("database")
class SlackTurnExcludesAppEntriesMigrationTest {
    private static final TestDatabase DATABASE =
            PostgreSQLTestContainer.createDatabase("slack_turn_excludes_app_entries");

    @Test
    void shouldAdvanceTheEpochOfEachMainConversationWithASlackEntry() throws Exception {
        try (Connection connection =
                        DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TABLE conversation (
                        id uuid PRIMARY KEY, workspace_id bigint NOT NULL, account_id bigint NOT NULL,
                        parent_conversation_id uuid, scope_epoch bigint NOT NULL
                    );
                    CREATE TABLE conversation_entry (
                        id uuid PRIMARY KEY, workspace_id bigint NOT NULL, account_id bigint NOT NULL,
                        conversation_id uuid NOT NULL, surface varchar(8) NOT NULL
                    );
                    INSERT INTO conversation (id, workspace_id, account_id, parent_conversation_id, scope_epoch) VALUES
                        ('00000000-0000-0000-0000-0000000000a0', 1, 10, NULL, 2),
                        ('00000000-0000-0000-0000-0000000000a1', 1, 10, '00000000-0000-0000-0000-0000000000a0', 0),
                        ('00000000-0000-0000-0000-0000000000b0', 1, 11, NULL, 0),
                        ('00000000-0000-0000-0000-0000000000c0', 2, 10, NULL, 0);
                    INSERT INTO conversation_entry (id, workspace_id, account_id, conversation_id, surface) VALUES
                        ('00000000-0000-0000-0000-000000000001', 1, 10, '00000000-0000-0000-0000-0000000000a0', 'APP'),
                        ('00000000-0000-0000-0000-000000000002', 1, 10, '00000000-0000-0000-0000-0000000000a1', 'SLACK'),
                        ('00000000-0000-0000-0000-000000000003', 1, 11, '00000000-0000-0000-0000-0000000000b0', 'APP'),
                        ('00000000-0000-0000-0000-000000000004', 2, 10, '00000000-0000-0000-0000-0000000000c0', 'APP');
                    """);
            connection.commit();

            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (Liquibase liquibase = new Liquibase(changelog(), new ClassLoaderResourceAccessor(), database)) {
                liquibase.update(new Contexts("prod"), new LabelExpression());

                assertThat(epoch(connection, "a0")).isEqualTo(3);
                assertThat(epoch(connection, "a1")).isZero();
                assertThat(epoch(connection, "b0")).isZero();
                assertThat(epoch(connection, "c0")).isZero();
            }
        }
    }

    /** The change set's file, found by its slug: a reorder renames the timestamp. */
    private static String changelog() throws IOException {
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-fix-slack-turn-excludes-app-entries.xml");
        assertThat(files).hasSize(1);
        return "db/changelog/next/" + Objects.requireNonNull(files[0].getFilename());
    }

    private static long epoch(Connection connection, String conversation) throws SQLException {
        try (var select = connection.prepareStatement("SELECT scope_epoch FROM conversation WHERE id = ?::uuid")) {
            select.setString(1, "00000000-0000-0000-0000-0000000000" + conversation);
            try (var rows = select.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getLong(1);
            }
        }
    }
}
