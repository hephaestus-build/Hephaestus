package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The partial unique index releases an installation when its workspace disconnects. */
@Tag("database")
class GitHubInstallationUniquenessDatabaseTest {

    private static final String INDEX = "uq_connection_workspace_github_installation";
    private static final TestDatabase DATABASE =
            PostgreSQLTestContainer.createDatabase("github_installation_uniqueness");

    /** 994001 holds installation 500 and 994002 holds 600. 994004 once held 800 and left it. */
    private static final String SEED = """
            INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, server_url, origin, github_installation_id, config)
            VALUES (994101, 994001, 'GITHUB', '500', 'ACTIVE', 'https://github.com', 'https://github.com', 500, '{"mode":"GITHUB_APP"}'),
                   (994102, 994002, 'GITHUB', '600', 'ACTIVE', 'https://github.com', 'https://github.com', 600, '{"mode":"GITHUB_APP"}'),
                   (994104, 994004, 'GITHUB', '800', 'DISCONNECTED', 'https://github.com', 'https://github.com', 800, '{"mode":"GITHUB_APP"}');
            """;

    @BeforeAll
    static void migrateAndSeed() throws Exception {
        PostgreSQLTestContainer.migrateDatabase(DATABASE, "prod");
        NativeOrganization.seed(DATABASE);
        NativeOrganization.workspaces(DATABASE, 994001, 994002, 994004, 994201, 994202);
        try (Connection connection = connect(DATABASE);
                var statement = connection.createStatement()) {
            statement.execute(SEED);
        }
    }

    @Test
    void shouldRefuseTheSameInstallationTwiceInOneWorkspace() {
        assertThatThrownBy(() -> inRolledBackTransaction(gitHubApp(994001, "500", "ACTIVE")))
                .hasMessageContaining(INDEX);
    }

    @Test
    void shouldAllowAnInstallationToBeHeldAgainOnceItsHolderDisconnected() {
        assertThatCode(() -> inRolledBackTransaction(
                        gitHubApp(994004, "800", "ACTIVE") + gitHubApp(994202, "600", "DISCONNECTED")))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldLeaveTokenConnectionsOutOfTheIndex() {
        String pat = "', 'ACTIVE', 'https://github.com', 'https://github.com', '{\"mode\":\"GITHUB_PAT\"}');";
        assertThatCode(() -> inRolledBackTransaction(
                        "INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin, config)"
                                + " VALUES (994201, 'GITHUB', 'pat" + pat
                                + "INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin, config)"
                                + " VALUES (994202, 'GITHUB', 'pat" + pat))
                .doesNotThrowAnyException();
    }

    /** Runs {@code sql} in a transaction it rolls back, so no test sees the rows of another. */
    private static void inRolledBackTransaction(String sql) throws SQLException {
        try (Connection connection = connect(DATABASE)) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute(sql);
            } finally {
                connection.rollback();
            }
        }
    }

    private static String gitHubApp(long workspaceId, String installationId, String state) {
        return "INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, server_url, origin, github_installation_id, config)"
                + " VALUES (" + workspaceId + ", 'GITHUB', '" + installationId + "', '" + state
                + "', 'https://github.com', 'https://github.com', " + installationId
                + ", '{\"mode\":\"GITHUB_APP\"}');";
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(
                NativeOrganization.jdbcUrl(database), database.username(), database.password());
    }
}
