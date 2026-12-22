package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * One source-control tool for each workspace (ADR 0194). Hibernate's schema has no partial indexes, so only the
 * migrated database can prove the rule.
 */
@Tag("database")
class SourceControlConnectionUniquenessDatabaseTest {
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createDatabase("one_source_control_tool");

    @BeforeAll
    static void migrate() throws Exception {
        PostgreSQLTestContainer.migrateDatabase(DATABASE, "prod");
    }

    @Test
    void shouldRefuseASecondActiveSourceControlTool() {
        assertThatThrownBy(() -> inRolledBackTransaction(gitHub("ACTIVE") + gitLab("ACTIVE")))
                .hasMessageContaining("uq_connection_one_active_scm_per_workspace");
    }

    @Test
    void shouldAcceptTheOtherToolAfterTheFirstOneEnded() {
        assertThatCode(() -> inRolledBackTransaction(gitHub("UNINSTALLED") + gitLab("ACTIVE")))
                .doesNotThrowAnyException();
    }

    private static void inRolledBackTransaction(String connections) throws SQLException {
        try (var connection =
                DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)"
                        + " VALUES (995001, 'one-tool', 'ORG', 'One tool', 'one-tool', 'ACTIVE');" + connections);
            } finally {
                connection.rollback();
            }
        }
    }

    private static String gitHub(String state) {
        return connection("GITHUB", "500", state, "https://github.com", "github_installation_id", 500, "GITHUB_APP");
    }

    private static String gitLab(String state) {
        String server = "https://gitlab.example.test";
        return connection("GITLAB", server, state, server, "gitlab_group_id", 7, "GITLAB");
    }

    private static String connection(
            String kind, String instanceKey, String state, String server, String idColumn, long id, String mode) {
        return "INSERT INTO connection (workspace_id, kind, instance_key, state, server_url, origin, " + idColumn
                + ", config) VALUES (995001, '" + kind + "', '" + instanceKey + "', '" + state + "', '" + server
                + "', '"
                + server + "', " + id + ", '{\"mode\":\"" + mode + "\"}');";
    }
}
