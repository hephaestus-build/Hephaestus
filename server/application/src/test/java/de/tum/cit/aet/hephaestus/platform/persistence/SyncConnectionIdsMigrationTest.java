package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.Locale;
import java.util.Objects;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@Tag("database")
class SyncConnectionIdsMigrationTest {
    @Test
    void shouldResumeAfterTheSchemaCommitsAndKeepTheWorkspaceFenceOnRollback() throws Exception {
        migrateAfterCommit(CommittedSchema.INTACT);
    }

    private enum CommittedSchema {
        INTACT,
        SINGLE_COLUMN_FENCE,
        INCLUDED_COLUMN
    }

    @ParameterizedTest
    @EnumSource(value = CommittedSchema.class, mode = EnumSource.Mode.EXCLUDE, names = "INTACT")
    void shouldStopInsteadOfRecordingAnIncompatibleSchema(CommittedSchema schema) throws Exception {
        migrateAfterCommit(schema);
    }

    private void migrateAfterCommit(CommittedSchema schema) throws Exception {
        var fixture = PostgreSQLTestContainer.createDatabase(
                "sync_connection_ids_" + schema.name().toLowerCase(Locale.ROOT));
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-refactor-sync-connection-ids.xml");
        assertThat(files).hasSize(1);
        String changelog = "db/changelog/next/" + Objects.requireNonNull(files[0].getFilename());
        try (var connection = DriverManager.getConnection(fixture.jdbcUrl(), fixture.username(), fixture.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TABLE workspace (id bigint PRIMARY KEY);
                    CREATE TABLE connection (id bigint PRIMARY KEY, workspace_id bigint, UNIQUE (id, workspace_id));
                    CREATE TABLE sync_job (
                        workspace_id bigint CONSTRAINT fk_sync_job_workspace REFERENCES workspace(id),
                        connection_id bigint CONSTRAINT fk_sync_job_connection REFERENCES connection(id),
                        CONSTRAINT fk_sync_job_connection_workspace FOREIGN KEY (connection_id, workspace_id)
                            REFERENCES connection(id, workspace_id));
                    CREATE TABLE connection_activity (
                        connection_id bigint CONSTRAINT fk_connection_activity_connection REFERENCES connection(id) ON DELETE CASCADE);
                    INSERT INTO workspace VALUES (1), (2);
                    INSERT INTO connection VALUES (10, 1), (20, 2);
                    INSERT INTO sync_job VALUES (1, 10);
                    INSERT INTO connection_activity VALUES (20);
                    """);
            connection.commit();
            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (var liquibase = new Liquibase(changelog, new ClassLoaderResourceAccessor(), database)) {
                var contexts = new Contexts("prod");
                var labels = new LabelExpression();
                liquibase.update(contexts, labels);
                // Simulate a stop after DDL commit and before recording the changes in this disposable database.
                statement.execute("DELETE FROM databasechangelog");
                if (schema == CommittedSchema.SINGLE_COLUMN_FENCE) {
                    statement.execute("""
                            ALTER TABLE sync_job DROP CONSTRAINT sfk_sync_job_connection_workspace;
                            ALTER TABLE sync_job ADD CONSTRAINT sfk_sync_job_connection_workspace
                                FOREIGN KEY (connection_id) REFERENCES connection(id);
                            """);
                    connection.commit();
                    assertThatThrownBy(() -> liquibase.update(contexts, labels))
                            .hasStackTraceContaining("fk_sync_job_workspace")
                            .hasStackTraceContaining("does not exist");
                    return;
                }
                if (schema == CommittedSchema.INCLUDED_COLUMN) {
                    statement.execute("""
                            DROP INDEX ix_sync_job_workspace_connection;
                            CREATE INDEX ix_sync_job_workspace_connection ON sync_job(workspace_id) INCLUDE(connection_id);
                            """);
                    connection.commit();
                    assertThatThrownBy(() -> liquibase.update(contexts, labels))
                            .hasStackTraceContaining("ix_sync_job_workspace_connection")
                            .hasStackTraceContaining("already exists");
                    return;
                }
                connection.commit();
                liquibase.update(contexts, labels);
                assertThatThrownBy(() -> statement.executeUpdate("INSERT INTO sync_job VALUES (2, 10)"))
                        .hasMessageContaining("sfk_sync_job_connection_workspace");
                connection.rollback();
                liquibase.rollback(2, contexts, labels);
                assertThatThrownBy(() -> statement.executeUpdate("INSERT INTO sync_job VALUES (2, 10)"))
                        .hasMessageContaining("fk_sync_job_connection_workspace");
                connection.rollback();
                assertThat(statement.executeUpdate("DELETE FROM connection WHERE id = 20"))
                        .isEqualTo(1);
                assertThat(statement.executeUpdate("DELETE FROM connection_activity"))
                        .isZero();
                assertThat(statement.executeUpdate(
                                "DELETE FROM sync_job WHERE workspace_id = 1 AND connection_id = 10"))
                        .isEqualTo(1);
            }
        }
    }
}
