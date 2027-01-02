package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Different accounts can supply work together. A workspace connects to each installation once. */
@Tag("database")
class SourceControlConnectionUniquenessDatabaseTest {
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createDatabase("source_control_accounts");

    @BeforeAll
    static void migrate() throws Exception {
        PostgreSQLTestContainer.migrateDatabase(DATABASE, "prod");
        NativeOrganization.seed(DATABASE);
    }

    @Test
    void shouldKeepDifferentAccountsActiveTogether() {
        assertThatCode(() -> inRolledBackTransaction(gitHub("ACTIVE")
                        + gitLab("ACTIVE")
                        + connection(
                                "GITLAB", "ACTIVE", "https://gitlab.example.test", "gitlab_group_id", 9, "GITLAB")))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseTheSameInstallationTwice() {
        assertThatThrownBy(() -> inRolledBackTransaction(gitHub("ACTIVE") + gitHub("ACTIVE")))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("github_installation");
    }

    @Test
    void shouldAcceptTheOtherToolAfterTheFirstOneEnded() {
        assertThatCode(() -> inRolledBackTransaction(gitHub("DISCONNECTED") + gitLab("ACTIVE")))
                .doesNotThrowAnyException();
    }

    private static void inRolledBackTransaction(String connections) throws SQLException {
        try (var connection = DriverManager.getConnection(
                NativeOrganization.jdbcUrl(DATABASE), DATABASE.username(), DATABASE.password())) {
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
        return connection("GITHUB", state, "https://github.com", "github_installation_id", 500, "GITHUB_APP");
    }

    private static String gitLab(String state) {
        String server = "https://gitlab.example.test";
        return connection("GITLAB", state, server, "gitlab_group_id", 7, "GITLAB");
    }

    private static String connection(String kind, String state, String server, String idColumn, long id, String mode) {
        return "INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin, "
                + idColumn
                + ", config) VALUES (995001, '" + kind + "', gen_random_uuid()::text, '" + state + "', '" + server
                + "', '"
                + server + "', " + id + ", '{\"mode\":\"" + mode + "\"}');";
    }
}
