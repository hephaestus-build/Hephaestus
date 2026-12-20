package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Types;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A personal AI call's permit has no workspace and is interactive; a batch call still needs a workspace. */
@Tag("database")
class LlmCallPermitPersonalMigrationTest {

    private static final String CHANGELOG = "feat-personal-call-permits.xml";
    private static final String CHECK = "ck_llm_call_permit_band";
    private static final Contexts CONTEXTS = new Contexts("prod");
    private static final LabelExpression LABELS = new LabelExpression();
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createDatabase("llm_call_permit_personal");

    @Test
    void shouldAdmitAnInteractivePermitWithoutAWorkspaceWhenTheChangelogRuns() throws Exception {
        try (Connection connection = connect();
                Liquibase liquibase = liquibase(connection)) {
            var unrun = liquibase.listUnrunChangeSets(CONTEXTS, LABELS);
            int before = 0;
            while (!unrun.get(before).getFilePath().endsWith(CHANGELOG)) before++;
            liquibase.update(before, CONTEXTS, LABELS);
            pool();
            UUID draft = insert("BACKGROUND", null);
            UUID turn = insert("INTERACTIVE", 2L);
            assertThatThrownBy(() -> insert("INTERACTIVE", null)).hasMessageContaining(CHECK);

            liquibase.update(1, CONTEXTS, LABELS);

            UUID personal = insert("INTERACTIVE", null);
            assertThat(exists(draft)).isTrue();
            assertThat(exists(turn)).isTrue();
            assertThat(exists(personal)).isTrue();
            assertThatThrownBy(() -> insert("BATCH", null)).hasMessageContaining(CHECK);
            assertThatThrownBy(() -> insert("TURN", 2L)).hasMessageContaining(CHECK);

            liquibase.rollback(1, CONTEXTS, LABELS);

            assertThat(exists(personal)).isFalse();
            assertThat(exists(draft)).isTrue();
            assertThat(exists(turn)).isTrue();
            assertThatThrownBy(() -> insert("INTERACTIVE", null)).hasMessageContaining(CHECK);
        }
    }

    private static void pool() throws SQLException {
        try (Connection connection = connect();
                var statement = connection.createStatement()) {
            statement.execute(
                    "INSERT INTO llm_call_pool (id, slug, display_name, created_at) VALUES (1, 'pool', 'Pool',"
                            + " clock_timestamp())");
        }
    }

    private static UUID insert(String band, @Nullable Long workspace) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = connect();
                var statement = connection.prepareStatement("""
                        INSERT INTO llm_call_permit (id, pool_id, worker_id, band, workspace_id, source_id, attempt,
                            state, acquired_at, renewed_at, requests, tokens)
                        VALUES (?, 1, 'worker', ?, ?, ?, 0, 'WAITING', clock_timestamp(), clock_timestamp(), 0, 0)
                        """)) {
            statement.setObject(1, id);
            statement.setString(2, band);
            statement.setObject(3, workspace, Types.BIGINT);
            statement.setObject(4, UUID.randomUUID());
            statement.executeUpdate();
        }
        return id;
    }

    private static boolean exists(UUID permit) throws SQLException {
        try (Connection connection = connect();
                var statement = connection.prepareStatement("SELECT 1 FROM llm_call_permit WHERE id = ?")) {
            statement.setObject(1, permit);
            try (var rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        var database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
        var liquibase = new Liquibase("db/master.xml", new ClassLoaderResourceAccessor(), database);
        // This fixture resumes a deliberately partial history before the production entry boundary.
        liquibase
                .getDatabaseChangeLog()
                .getPreconditions()
                .getNestedPreconditions()
                .clear();
        return liquibase;
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
    }
}
