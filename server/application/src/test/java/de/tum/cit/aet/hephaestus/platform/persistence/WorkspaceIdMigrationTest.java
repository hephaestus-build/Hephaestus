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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@Tag("database")
class WorkspaceIdMigrationTest {
    private static final Contexts CONTEXTS = new Contexts("prod");
    private static final LabelExpression LABELS = new LabelExpression();

    private enum WorkspaceKey {
        CONNECTION("connection", 1, "NO ACTION"),
        PRACTICE("practice", 1, "RESTRICT"),
        PRACTICE_GROUP("practice_group", 2, "RESTRICT");

        private final String table;
        private final int workspaceId;
        private final String deleteRule;

        WorkspaceKey(String table, int workspaceId, String deleteRule) {
            this.table = table;
            this.workspaceId = workspaceId;
            this.deleteRule = deleteRule;
        }

        private String oldName() {
            return "fk_" + table + "_workspace";
        }

        private String newName() {
            return "s" + oldName();
        }
    }

    @FunctionalInterface
    private interface Migration {
        void run(Connection connection, Statement statement, Liquibase liquibase) throws Exception;
    }

    @ParameterizedTest
    @EnumSource(WorkspaceKey.class)
    void shouldKeepTheRowsAndTheDeleteRuleThroughUpgradeRetryAndRollback(WorkspaceKey key) throws Exception {
        migrate(key, "", (connection, statement, liquibase) -> {
            liquibase.update(CONTEXTS, LABELS);
            assertWorkspaceKey(connection, statement, key, key.newName());

            // Simulate a stop after DDL commit and before recording the changes in this disposable database.
            statement.execute("DELETE FROM databasechangelog");
            connection.commit();
            liquibase.update(CONTEXTS, LABELS);
            assertWorkspaceKey(connection, statement, key, key.newName());

            liquibase.rollback(key == WorkspaceKey.CONNECTION ? 1 : 2, CONTEXTS, LABELS);
            assertWorkspaceKey(connection, statement, key, key.oldName());
        });
    }

    @ParameterizedTest
    @EnumSource(WorkspaceKey.class)
    void shouldRefuseToRecordARenamedKeyWithACascadingDelete(WorkspaceKey key) throws Exception {
        migrate(key, "_cascade", (connection, statement, liquibase) -> {
            statement.execute("""
                    ALTER TABLE %s DROP CONSTRAINT %s;
                    ALTER TABLE %s ADD CONSTRAINT %s
                        FOREIGN KEY (workspace_id) REFERENCES workspace(id) ON DELETE CASCADE;
                    """.formatted(key.table, key.oldName(), key.table, key.newName()));
            connection.commit();
            assertThatThrownBy(() -> liquibase.update(CONTEXTS, LABELS))
                    .hasStackTraceContaining("\"" + key.oldName())
                    .hasStackTraceContaining("does not exist");
        });
    }

    private static void assertWorkspaceKey(Connection connection, Statement statement, WorkspaceKey key, String name)
            throws SQLException {
        assertThatThrownBy(() -> statement.executeUpdate("INSERT INTO " + key.table + " VALUES (20, 3)"))
                .hasMessageContaining("\"" + name + "\"");
        connection.rollback();
        assertThatThrownBy(() -> statement.executeUpdate("DELETE FROM workspace WHERE id = " + key.workspaceId))
                .hasMessageContaining("\"" + name + "\"");
        connection.rollback();
        try (var rows = statement.executeQuery("SELECT workspace_id FROM " + key.table + " WHERE id = 10")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getLong(1)).isEqualTo(key.workspaceId);
        }
    }

    private static void migrate(WorkspaceKey key, String databaseSuffix, Migration migration) throws Exception {
        var fixture = PostgreSQLTestContainer.createDatabase(key.table + "_workspace_id" + databaseSuffix);
        String scope = key == WorkspaceKey.CONNECTION ? "connection" : "practices";
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-refactor-" + scope + "-workspace-id.xml");
        assertThat(files).hasSize(1);
        String changelog = "db/changelog/next/" + Objects.requireNonNull(files[0].getFilename());
        try (var connection = DriverManager.getConnection(fixture.jdbcUrl(), fixture.username(), fixture.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TABLE workspace (id bigint PRIMARY KEY);
                    INSERT INTO workspace VALUES (1), (2);
                    """);
            if (key == WorkspaceKey.CONNECTION) {
                createTable(statement, key);
            } else {
                createTable(statement, WorkspaceKey.PRACTICE);
                createTable(statement, WorkspaceKey.PRACTICE_GROUP);
            }
            connection.commit();
            var target =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (var liquibase = new Liquibase(changelog, new ClassLoaderResourceAccessor(), target)) {
                migration.run(connection, statement, liquibase);
            }
        }
    }

    private static void createTable(Statement statement, WorkspaceKey key) throws SQLException {
        statement.execute("""
                CREATE TABLE %s (
                    id bigint PRIMARY KEY,
                    workspace_id bigint NOT NULL CONSTRAINT %s REFERENCES workspace(id) ON DELETE %s);
                INSERT INTO %s VALUES (10, %d);
                """.formatted(key.table, key.oldName(), key.deleteRule, key.table, key.workspaceId));
    }
}
