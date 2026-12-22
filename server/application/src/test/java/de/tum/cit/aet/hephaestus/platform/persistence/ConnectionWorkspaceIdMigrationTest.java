package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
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

@Tag("database")
class ConnectionWorkspaceIdMigrationTest {
    private static final Contexts CONTEXTS = new Contexts("prod");
    private static final LabelExpression LABELS = new LabelExpression();

    @FunctionalInterface
    private interface Migration {
        void run(Connection connection, Statement statement, Liquibase liquibase) throws Exception;
    }

    @Test
    void shouldKeepTheRowsAndTheDeleteRuleThroughUpgradeRetryAndRollback() throws Exception {
        migrate("connection_workspace_id", (connection, statement, liquibase) -> {
            liquibase.update(CONTEXTS, LABELS);
            assertRefuses(connection, statement, "sfk_connection_workspace");

            // Simulate a stop after DDL commit and before recording the changes in this disposable database.
            statement.execute("DELETE FROM databasechangelog");
            connection.commit();
            liquibase.update(CONTEXTS, LABELS);
            assertRefuses(connection, statement, "sfk_connection_workspace");

            liquibase.rollback(1, CONTEXTS, LABELS);
            assertRefuses(connection, statement, "\"fk_connection_workspace");
            try (var rows = statement.executeQuery("SELECT workspace_id FROM connection WHERE id = 10")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isEqualTo(1);
            }
        });
    }

    @Test
    void shouldStopInsteadOfRecordingAKeyThatDeletesConnections() throws Exception {
        migrate("connection_workspace_id_cascade", (connection, statement, liquibase) -> {
            statement.execute("""
                    ALTER TABLE connection DROP CONSTRAINT fk_connection_workspace;
                    ALTER TABLE connection ADD CONSTRAINT sfk_connection_workspace
                        FOREIGN KEY (workspace_id) REFERENCES workspace(id) ON DELETE CASCADE;
                    """);
            connection.commit();
            assertThatThrownBy(() -> liquibase.update(CONTEXTS, LABELS))
                    .hasStackTraceContaining("\"fk_connection_workspace")
                    .hasStackTraceContaining("does not exist");
        });
    }

    /** A connection cannot name a missing workspace, and a workspace with a connection cannot go. */
    private static void assertRefuses(Connection connection, Statement statement, String constraint)
            throws SQLException {
        assertThatThrownBy(() -> statement.executeUpdate("INSERT INTO connection VALUES (20, 2)"))
                .hasMessageContaining(constraint);
        connection.rollback();
        assertThatThrownBy(() -> statement.executeUpdate("DELETE FROM workspace WHERE id = 1"))
                .hasMessageContaining(constraint);
        connection.rollback();
    }

    private static void migrate(String database, Migration migration) throws Exception {
        var fixture = PostgreSQLTestContainer.createDatabase(database);
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-refactor-connection-workspace-id.xml");
        assertThat(files).hasSize(1);
        String changelog = "db/changelog/next/" + Objects.requireNonNull(files[0].getFilename());
        try (var connection = DriverManager.getConnection(fixture.jdbcUrl(), fixture.username(), fixture.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TABLE workspace (id bigint PRIMARY KEY);
                    CREATE TABLE connection (
                        id bigint PRIMARY KEY,
                        workspace_id bigint NOT NULL CONSTRAINT fk_connection_workspace REFERENCES workspace(id));
                    INSERT INTO workspace VALUES (1);
                    INSERT INTO connection VALUES (10, 1);
                    """);
            connection.commit();
            var target =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (var liquibase = new Liquibase(changelog, new ClassLoaderResourceAccessor(), target)) {
                migration.run(connection, statement, liquibase);
            }
        }
    }
}
