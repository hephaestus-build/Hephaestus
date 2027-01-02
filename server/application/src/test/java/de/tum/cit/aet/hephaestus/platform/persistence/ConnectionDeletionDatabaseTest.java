package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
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
        UNION ALL SELECT 'grant ' || to_jsonb(g)::text FROM slack.direct_message_grant g
        UNION ALL SELECT 'member ' || to_jsonb(m)::text FROM connection_member m ORDER BY 1
        """;

    @Test
    void shouldKeepListingsInTheirWorkspaceAndLetEachPersonExportAndEraseOnlyTheirOwn() {
        var database = NativePracticeFixture.database("prod");
        NativeOrganization.seed(database);
        NativeOrganization.workspaces(database, 971803, 971804);
        NativeOrganization.gitLabConnections(database, 971803, 971804);
        var owner = NativeOrganization.bind(database);
        PracticeDatabase.execute(owner, """
            INSERT INTO account(id, display_name) VALUES (971801, 'Alex'), (971802, 'Sam');
            INSERT INTO membership(account_id,workspace_id) VALUES (971801,971803),(971801,971804),(971802,971803);
            INSERT INTO connection_member(workspace_id, account_id, connection_id)
            VALUES (971803,971801,971803),(971804,971801,971804),(971803,971802,971803);
            """);
        var app = PostgreSQLTestContainer.asApplication(owner);
        var workspace = new TestDatabase(
                app.jdbcUrl() + "%20-c%20hephaestus.owner_workspace=971803", app.username(), app.password());
        var person = new TestDatabase(
                app.jdbcUrl() + "%20-c%20hephaestus.owner_account=971801", app.username(), app.password());
        var listings = "SELECT concat_ws(' ',account_id,connection_id) FROM connection_member ORDER BY 1";
        assertThatThrownBy(() -> PracticeDatabase.column(app, listings))
                .hasStackTraceContaining("no workspace is bound");
        assertThat(PracticeDatabase.column(workspace, listings)).containsExactly("971801 971803", "971802 971803");
        assertThat(PracticeDatabase.column(person, listings)).containsExactly("971801 971803", "971801 971804");
        assertThatThrownBy(() -> PracticeDatabase.execute(workspace, """
                INSERT INTO connection_member(workspace_id,account_id,connection_id)
                VALUES (971804,971801,971804) ON CONFLICT DO NOTHING
                """))
                .rootCause()
                .hasMessageContaining("row-level security policy");
        PracticeDatabase.execute(person, "DELETE FROM connection_member");
        assertThat(PracticeDatabase.column(owner, listings)).containsExactly("971802 971803");
        PracticeDatabase.execute(owner, "DELETE FROM membership WHERE account_id=971802");
        assertThat(PracticeDatabase.column(owner, listings)).isEmpty();
    }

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
            INSERT INTO connection_member(workspace_id, account_id, connection_id) VALUES (971803, 971801, 971803);
            INSERT INTO slack.direct_message_grant(workspace_id, account_id, connection_id, slack_user_id)
            VALUES (971803, 971801, 971803, 'U971803');
            """);
        var rows = PracticeDatabase.column(owner, ROWS);
        assertThat(rows).hasSize(KEY_OF_CONNECTION.size() + 2);

        PracticeDatabase.execute(owner, "UPDATE connection SET sets_roles = true WHERE id = 971803");
        Map.of(
                        "sfk_connection_member_connection",
                        "INSERT INTO connection_member(workspace_id, account_id, connection_id)"
                                + " VALUES (971803, 971801, 971804)",
                        "uq_connection_one_sets_roles",
                        "UPDATE connection SET sets_roles = true, workspace_id = 971803 WHERE id = 971804",
                        "ck_connection_token_account",
                        "UPDATE connection SET config = config || '{\"accountId\": 7}', root_native_id = 8,"
                                + " root_type = 'ORG', root_path = 'acme' WHERE id = 971803")
                .forEach((rule, change) -> assertThatThrownBy(() -> PracticeDatabase.execute(owner, change))
                        .hasStackTraceContaining(rule));

        KEY_OF_CONNECTION.forEach((id, key) -> assertThatThrownBy(
                        () -> PracticeDatabase.execute(owner, "DELETE FROM connection WHERE id = " + id))
                .hasStackTraceContaining(key));
        assertThat(PracticeDatabase.column(owner, ROWS)).isEqualTo(rows);
        PracticeDatabase.execute(owner, "DELETE FROM connection WHERE id = 971803");
        assertThat(PracticeDatabase.column(owner, ROWS))
                .hasSize(KEY_OF_CONNECTION.size())
                .noneMatch(row -> row.startsWith("grant ") || row.startsWith("member "));
        PracticeDatabase.execute(owner, "DELETE FROM connection WHERE id = 971804");
    }
}
