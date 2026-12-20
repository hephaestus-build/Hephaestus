package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * #6172: an installation step that ran before this release left no record for a later purge. The upgrade sends every
 * unfinished person erasure through that step again: it removes the step's receipt and the rows a Resume marked, and it
 * names each frozen connection's workspace in its key, while the connection still exists. A complete erasure is left
 * as it is, also when the changelog runs again.
 */
@Tag("database")
class ErasedNamespaceMigrationTest {
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createDatabase("erased_namespace_at_purge");
    private static final String CHANGELOG = "db/changelog/next/20261207190757-fix-erased-namespace-at-purge.xml";
    private static final String SELECTION = """
            {"installation_account":{"rows":[{"columns":{"id":"1"}},{"columns":{"id":"9"}}],
             "unerased":[{"columns":{"id":"1"}}],"erasedBefore":3},
             "membership":{"rows":[{"columns":{"id":"5"}}]}}""";
    private static final String RECEIPTS = """
            {"installation_account":{"count":1,"erasedAt":"2026-12-01T00:00:00Z"},
             "membership":{"count":1,"erasedAt":"2026-12-01T00:00:00Z"}}""";
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void shouldSendEveryUnfinishedErasureThroughTheInstallationStepAgainWhenTheChangelogRunsAgain() throws Exception {
        try (Connection connection =
                        DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TABLE workspace (id bigint PRIMARY KEY);
                    CREATE TABLE connection (id bigint PRIMARY KEY, workspace_id bigint NOT NULL);
                    CREATE TABLE person_data_request (
                        id varchar(8) PRIMARY KEY, state varchar(24) NOT NULL,
                        selections_json text, completed_json text NOT NULL
                    );
                    INSERT INTO workspace (id) VALUES (10);
                    INSERT INTO connection (id, workspace_id) VALUES (1, 10);
                    """);
            for (String id : new String[] {"failed", "complete"}) {
                try (var insert = connection.prepareStatement("INSERT INTO person_data_request VALUES (?, ?, ?, ?)")) {
                    insert.setString(1, id);
                    insert.setString(2, id.equals("failed") ? "FAILED" : "COMPLETE");
                    insert.setString(3, SELECTION);
                    insert.setString(4, RECEIPTS);
                    insert.executeUpdate();
                }
            }
            connection.commit();

            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (Liquibase liquibase = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database)) {
                var contexts = new Contexts("prod");
                var labels = new LabelExpression();
                liquibase.update(contexts, labels);
                // Liquibase commits a change set before its history row, so a stopped run applies it again.
                statement.execute("DELETE FROM databasechangelog WHERE id LIKE '%-unfinished-installation-steps'");
                connection.commit();
                liquibase.update(contexts, labels);

                JsonNode failed = json(connection, "failed", "selections_json");
                assertThat(failed.path("installation_account").path("rows").toString())
                        .isEqualTo(
                                "[{\"columns\":{\"id\":\"1\",\"workspace_id\":\"10\"}},{\"columns\":{\"id\":\"9\"}}]");
                assertThat(failed.path("installation_account").has("unerased")).isFalse();
                assertThat(failed.path("installation_account").has("erasedBefore"))
                        .isFalse();
                assertThat(failed.path("membership"))
                        .isEqualTo(mapper.readTree(SELECTION).path("membership"));
                JsonNode receipts = json(connection, "failed", "completed_json");
                assertThat(receipts.has("installation_account")).isFalse();
                assertThat(receipts.has("membership")).isTrue();

                assertThat(json(connection, "complete", "selections_json")).isEqualTo(mapper.readTree(SELECTION));
                assertThat(json(connection, "complete", "completed_json")).isEqualTo(mapper.readTree(RECEIPTS));

                assertThatThrownBy(() -> liquibase.rollback(1, contexts, labels))
                        .hasStackTraceContaining("Restore the database backup taken before this upgrade");
            }
        }
    }

    private JsonNode json(Connection connection, String id, String column) throws SQLException {
        try (var select = connection.prepareStatement("SELECT " + column + " FROM person_data_request WHERE id = ?")) {
            select.setString(1, id);
            try (var rows = select.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return mapper.readTree(rows.getString(1));
            }
        }
    }
}
