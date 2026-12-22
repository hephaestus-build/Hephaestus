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
        return connection("GITHUB", "500", state, "{\"type\":\"GITHUB_APP\",\"installationId\":500}");
    }

    private static String gitLab(String state) {
        return connection(
                "GITLAB",
                "https://gitlab.example.test",
                state,
                "{\"type\":\"GITLAB\",\"serverUrl\":\"https://gitlab.example.test\",\"gitlabGroupId\":7}");
    }

    private static String connection(String kind, String instanceKey, String state, String config) {
        return "INSERT INTO connection (workspace_id, kind, instance_key, state, config) VALUES (995001, '" + kind
                + "', '" + instanceKey + "', '" + state + "', '" + config + "');";
    }
}
