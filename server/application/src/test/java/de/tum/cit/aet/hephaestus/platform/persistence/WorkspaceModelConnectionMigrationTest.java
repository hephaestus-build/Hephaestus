package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

@Tag("database")
class WorkspaceModelConnectionMigrationTest {
    private static final String CHANGELOG = "-refactor-roots-workspace-model-key.xml";
    private static final String KEYS = """
            SELECT conname || ' ' || pg_get_constraintdef(oid) FROM pg_constraint
            WHERE conrelid = 'workspace_llm_model'::regclass AND confrelid = 'workspace_llm_connection'::regclass
            ORDER BY conname
            """;
    private static final String MODELS = """
            SELECT m.id || ':' || m.connection_id || ':' || p.id FROM workspace_llm_model m
            JOIN llm_call_pool p ON p.id = m.call_pool_id AND p.dedicated
            WHERE m.id IN (8101, 8102) ORDER BY m.id
            """;

    @Test
    void shouldKeepOnlyTheScopedKeyAndRestoreBothOnRollback() throws Exception {
        String name = "workspace_model_connection";
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        var app = PostgreSQLTestContainer.asApplication(database);
        execute(app, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                SELECT w, 'scope-' || w, 'Scope', 'scope-' || w, 'ORG', 'ACTIVE' FROM generate_series(8101,8102) w;
                INSERT INTO workspace_llm_connection(id, workspace_id, slug, display_name, base_url, api_protocol, created_at)
                SELECT w, w, 'scope', 'Scope', 'https://fixture.invalid', 'openai-completions', now()
                FROM generate_series(8101,8102) w;
                INSERT INTO workspace_llm_model(id, workspace_id, connection_id, slug, display_name, upstream_model_id, created_at)
                SELECT w, w, w, 'model', 'Model', 'model-' || w, now() FROM generate_series(8101,8102) w;
                INSERT INTO workspace_model_assignment(workspace_id, workspace_model_id, purpose)
                VALUES (8102, 8102, 'CONVERSATION')
                """);
        var models = column(app, MODELS);
        assertThat(models).hasSize(2);
        var keys = column(app, KEYS);
        assertThat(keys).hasSize(2);
        try (var connection = PracticeMigrationFixture.dataSource(owner).getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(column(app, KEYS)).containsExactly(keys.getLast());
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(column(app, KEYS)).isEqualTo(keys);
            assertThat(column(app, MODELS)).isEqualTo(models);
            // Liquibase can stop after the DDL commits and before it records the change set.
            execute(owner, "ALTER TABLE workspace_llm_model DROP CONSTRAINT fk_ws_llm_model_connection");
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(column(app, KEYS)).containsExactly(keys.getLast());
        assertThat(column(app, MODELS)).isEqualTo(models);
        for (int connection : new int[] {8102, 8199}) {
            assertRefused(app, """
                    INSERT INTO workspace_llm_model(workspace_id, connection_id, slug, display_name, upstream_model_id, created_at)
                    VALUES (8101, %d, 'other', 'Other', 'other', now())
                    """.formatted(connection));
            assertRefused(app, "UPDATE workspace_llm_model SET connection_id = " + connection + " WHERE id = 8101");
        }
        assertThatThrownBy(() -> execute(app, "DELETE FROM workspace_llm_connection WHERE id = 8102"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("workspace_model_assignment");
        execute(app, "DELETE FROM workspace_llm_connection WHERE id = 8101");
        assertThat(column(app, MODELS)).containsExactly(models.getLast());
        assertThat(column(app, "SELECT id FROM workspace_llm_model WHERE id = 8101"))
                .isEmpty();
        assertThat(column(app, "SELECT id FROM llm_call_pool WHERE slug = 'own-workspace-model-8101'"))
                .isEmpty();
    }

    private static void assertRefused(TestDatabase app, String sql) {
        assertThatThrownBy(() -> execute(app, sql))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasStackTraceContaining("sfk_ws_llm_model_connection_scope");
    }
}
