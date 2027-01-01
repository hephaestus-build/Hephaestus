package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ConnectionDeletionDatabaseTest {
    /** Each connection has a row in one table of another module only, so one key alone decides about it. */
    private static final Map<Long, String> KEY_OF_CONNECTION = Map.of(
            971801L, "sfk_connection_activity_connection_workspace",
            971802L, "sfk_provider_credential_pause_connection_workspace");

    private static final String ROWS = """
        SELECT 'activity ' || to_jsonb(a)::text FROM connection_activity a
        UNION ALL SELECT 'pause ' || to_jsonb(p)::text FROM provider_credential_pause p
        UNION ALL SELECT 'grant ' || to_jsonb(g)::text FROM slack.direct_message_grant g ORDER BY 1
        """;

    @Test
    void shouldRefuseTheDeletionOfAConnectionWhileAnotherModuleHasRowsOfItAndKeepTheRows() throws Exception {
        String name =
                "connection_database_rules_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var migrated = PostgreSQLTestContainer.asOwner(database);
        PostgreSQLTestContainer.migrateDatabase(migrated, "prod");
        NativeOrganization.seed(migrated);
        NativeOrganization.workspaces(migrated, 971801, 971802, 971803, 971804);
        NativeOrganization.gitLabConnections(migrated, 971801, 971802, 971803, 971804);
        var owner = NativeOrganization.bind(migrated);
        PracticeDatabase.execute(owner, """
            INSERT INTO account(id, display_name) VALUES (971801, 'Member');
            INSERT INTO connection_activity(connection_id, workspace_id, last_event_at)
            VALUES (971801, 971801, now());
            INSERT INTO provider_credential_pause(connection_id, workspace_id, credentials_generation, paused_until)
            VALUES (971802, 971802, 0, now());
            INSERT INTO membership(account_id,workspace_id) VALUES(971801,971803);
            INSERT INTO slack.direct_message_grant(workspace_id, account_id, connection_id, slack_user_id)
            VALUES (971803, 971801, 971803, 'U971803');
            """);
        var rows = PracticeDatabase.column(owner, ROWS);
        assertThat(rows).hasSize(KEY_OF_CONNECTION.size() + 1);

        KEY_OF_CONNECTION.forEach((id, key) -> assertThatThrownBy(
                        () -> PracticeDatabase.execute(owner, "DELETE FROM connection WHERE id = " + id))
                .hasStackTraceContaining(key));
        assertThat(PracticeDatabase.column(owner, ROWS)).isEqualTo(rows);
        PracticeDatabase.execute(owner, "DELETE FROM connection WHERE id = 971803");
        assertThat(PracticeDatabase.column(owner, ROWS))
                .hasSize(KEY_OF_CONNECTION.size())
                .noneMatch(row -> row.startsWith("grant "));
        PracticeDatabase.execute(owner, "DELETE FROM connection WHERE id = 971804");
    }
}
