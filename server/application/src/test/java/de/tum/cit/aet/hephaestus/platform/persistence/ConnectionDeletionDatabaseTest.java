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
            971802L, "sfk_provider_credential_pause_connection_workspace",
            971803L, "sfk_slack_personal_context_grant_connection");

    private static final String ROWS = """
        SELECT 'activity ' || to_jsonb(a)::text FROM connection_activity a
        UNION ALL SELECT 'pause ' || to_jsonb(p)::text FROM provider_credential_pause p
        UNION ALL SELECT 'grant ' || to_jsonb(g)::text FROM slack.personal_context_grant g ORDER BY 1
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
        var owner = NativeOrganization.bind(migrated);
        PracticeDatabase.execute(owner, """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            SELECT id, 'rules-' || id, 'Rules', 'rules', 'ORG', 'ACTIVE' FROM generate_series(971801, 971804) AS id;
            INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, config, server_url, origin,
                                   gitlab_group_id)
            SELECT id, id, 'GITLAB', id::text, 'ACTIVE', '{"mode":"GITLAB"}', 'https://gitlab.com',
                'https://gitlab.com', id
            FROM generate_series(971801, 971804) AS id;
            INSERT INTO account(id, display_name) VALUES (971801, 'Member');
            INSERT INTO connection_activity(connection_id, workspace_id, last_event_at)
            VALUES (971801, 971801, now());
            INSERT INTO provider_credential_pause(connection_id, workspace_id, credentials_generation, paused_until)
            VALUES (971802, 971802, 0, now());
            INSERT INTO slack.personal_context_grant(workspace_id, account_id, connection_id, team_id, slack_user_id,
                                                     generation, terms_version, granted_at)
            VALUES (971803, 971801, 971803, 'T971803', 'U971803', 1, 1, now());
            """);
        var rows = PracticeDatabase.column(owner, ROWS);
        assertThat(rows).hasSize(KEY_OF_CONNECTION.size());

        KEY_OF_CONNECTION.forEach((id, key) -> assertThatThrownBy(
                        () -> PracticeDatabase.execute(owner, "DELETE FROM connection WHERE id = " + id))
                .hasStackTraceContaining(key));
        assertThat(PracticeDatabase.column(owner, ROWS)).isEqualTo(rows);
        PracticeDatabase.execute(owner, "DELETE FROM connection WHERE id = 971804");
    }
}
