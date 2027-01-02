package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.PermissionDeniedDataAccessException;

@Tag("database")
class ConnectionWebhookDatabaseTest {
    @Test
    void shouldLetTheServerAskForWebhooksWithoutAWorkspaceAndReadOnlyThoseOfItsOwn() throws Exception {
        var owner = copy(true);
        var app = PostgreSQLTestContainer.asApplication(owner);
        assertThat(PracticeDatabase.column(app, "SELECT public.connection_webhook_recorded()"))
                .containsExactly("f");
        PracticeDatabase.execute(owner, """
                UPDATE connection SET state = 'DISCONNECTED' WHERE id = 971901;
                INSERT INTO connection_webhook_registration (id, workspace_id, connection_id, target)
                VALUES ('00000000-0000-4000-8000-000000971901', 971901, 971901, 'PROJECT');
                INSERT INTO connection_webhook (id, registration_id, workspace_id, target, project_id, native_id)
                VALUES (gen_random_uuid(), '00000000-0000-4000-8000-000000971901', 971901, 'PROJECT', 3, '5');
                """);

        assertThat(PracticeDatabase.column(app, "SELECT public.connection_webhook_recorded()"))
                .containsExactly("t");
        assertThat(PracticeDatabase.column(
                        app, "SELECT connection_id FROM public.connection_webhook_holders('PROJECT', '5')"))
                .containsExactly("971901");
        assertThat(PracticeDatabase.column(
                        NativeOrganization.otherApplication(owner),
                        "SELECT connection_id FROM public.connection_webhook_holders('PROJECT', '5')"))
                .isEmpty();
        assertThatThrownBy(() -> PracticeDatabase.column(app, "SELECT id FROM connection_webhook"))
                .isInstanceOf(PermissionDeniedDataAccessException.class)
                .hasMessageContaining("no workspace is bound");
        assertThatThrownBy(() -> PracticeDatabase.column(app, "SELECT id FROM connection_webhook_registration"))
                .isInstanceOf(PermissionDeniedDataAccessException.class)
                .hasMessageContaining("no workspace is bound");
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            a second registration of a connection | uq_connection_webhook_registration_connection | (gen_random_uuid(), 971901, 971901, 'GROUP', NULL)
            a connection of another workspace     | sfk_connection_webhook_registration_owner     | (gen_random_uuid(), 971902, 971901, 'GROUP', NULL)
            a route without a subscription        | ck_connection_webhook_registration_route      | (gen_random_uuid(), 971902, 971902, 'GROUP', 'route')
            """)
    void shouldRefuseARegistrationWithoutOneOwner(String change, String constraint, String row) throws Exception {
        assertRefused(
                hooks(),
                "INSERT INTO connection_webhook_registration (id, workspace_id, connection_id, target, route) VALUES "
                        + row,
                constraint);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            a second webhook of a group          | uq_connection_webhook_project      | '00000000-0000-4000-8000-000000971901', 971901, 'GROUP', NULL, '6'
            a project webhook beside a group one | sfk_connection_webhook_registration | '00000000-0000-4000-8000-000000971902', 971902, 'PROJECT', 3, '6'
            another workspace                    | sfk_connection_webhook_registration | '00000000-0000-4000-8000-000000971902', 971901, 'GROUP', NULL, '6'
            a project webhook without a project  | ck_connection_webhook_project      | '00000000-0000-4000-8000-000000971901', 971901, 'PROJECT', NULL, '6'
            an ID that is not a number           | ck_connection_webhook_native_id    | '00000000-0000-4000-8000-000000971901', 971901, 'GROUP', NULL, 'six'
            """)
    void shouldRefuseAWebhookThatDoesNotFitItsRegistration(String change, String constraint, String values)
            throws Exception {
        assertRefused(
                hooks(),
                "INSERT INTO connection_webhook (id, registration_id, workspace_id, target, project_id, native_id)"
                        + " VALUES (gen_random_uuid(), " + values + ")",
                constraint);
    }

    @Test
    void shouldMatchAnOfferedAppToTheInstallationPathEvenWhenTheHostIsTheSame() throws Exception {
        var owner = copy(false);
        PracticeDatabase.execute(owner, """
                INSERT INTO integration_app (id,type,server_url,client_id,client_secret,scopes,version)
                VALUES ('00000000-0000-4000-8000-000000971901', 'OUTLINE', 'https://wiki.example.test',
                        'fixture', 'fixture', 'read', 0);
                INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, server_url, origin, config, app_id)
                VALUES (971901, 971901, 'OUTLINE', 'fixture', 'DISCONNECTED', 'https://wiki.example.test',
                        'https://wiki.example.test', '{"mode":"OUTLINE"}', '00000000-0000-4000-8000-000000971901')
                """);
        assertRefused(
                owner,
                "UPDATE connection SET server_url='https://wiki.example.test/other' WHERE id=971901",
                "This app is not available for the connection.");
    }

    @Test
    void shouldAdmitANewToolWithAnAddressAndKeepTheExistingAddressRules() throws Exception {
        var owner = copy(false);
        PracticeDatabase.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, server_url, origin, config)
                VALUES (971901, 971901, 'QUILLROOM', 'fixture', 'ACTIVE', 'https://quillroom.example.test',
                        'https://quillroom.example.test', '{"mode":"QUILLROOM"}')
                """);
        PracticeDatabase.execute(owner, """
                INSERT INTO sync_job (workspace_id, connection_id, kind, type, trigger_source)
                SELECT workspace_id, id, kind, 'INITIAL', 'LIFECYCLE' FROM connection WHERE id = 971901;
                INSERT INTO provider_resource_operation(id, identity_hash, kind, origin, resource_type, parent_id,
                    resource_id, state, created_at, updated_at, next_attempt_at, version, attempt_epoch, removal_attempts)
                VALUES (gen_random_uuid(), repeat('a',64), 'QUILLROOM', 'https://quillroom.example.test', 'SUBSCRIPTION',
                    '', '42', 'CONFIRMATION_REQUIRED', now(), now(), now(), 0, 0, 1)
                """);
        assertRefused(owner, "UPDATE sync_job SET kind = 'quillroom' WHERE connection_id = 971901", "ck_sync_job_kind");
        assertRefused(
                owner,
                "UPDATE provider_resource_operation SET kind = 'quillroom' WHERE kind = 'QUILLROOM'",
                "ck_provider_resource_operation_kind");
        for (String invalid : List.of("quillroom", "1ROOM", "QUILL-ROOM", "Q".repeat(17))) {
            assertRefused(owner, """
                    UPDATE connection SET kind = '%1$s', config = '{"mode":"%1$s"}' WHERE id = 971901
                    """.formatted(invalid), "ck_connection_kind");
        }
        assertRefused(owner, "UPDATE connection SET server_url = ' ' WHERE id = 971901", "ck_connection_address");
        assertRefused(owner, """
                UPDATE connection SET kind = 'FIGMA', origin = 'https://www.figma.com', config = '{"mode":"FIGMA"}' WHERE id = 971901
                """, "ck_connection_server_url");
        assertRefused(owner, """
                UPDATE connection SET state = 'DISCONNECTED', kind = 'SLACK', config = '{"mode":"SLACK"}', provider_team_id = 'T1',
                    origin = 'https://slack.com' WHERE id = 971901
                """, "ck_connection_server_url");
        assertRefused(owner, """
                UPDATE connection SET kind = 'GITHUB', config = '{"mode":"GITHUB_PAT"}', server_url = NULL,
                    origin = NULL WHERE id = 971901
                """, "ck_connection_server_url");
    }

    /** A migrated database in which connection 971901 holds a group webhook. Connection 971902 has an empty registration. */
    private static TestDatabase hooks() throws Exception {
        var owner = copy(true);
        PracticeDatabase.execute(owner, """
                INSERT INTO connection_webhook_registration (id, workspace_id, connection_id, target)
                VALUES ('00000000-0000-4000-8000-000000971901', 971901, 971901, 'GROUP'),
                       ('00000000-0000-4000-8000-000000971902', 971902, 971902, 'GROUP');
                INSERT INTO connection_webhook (id, registration_id, workspace_id, target, native_id)
                VALUES (gen_random_uuid(), '00000000-0000-4000-8000-000000971901', 971901, 'GROUP', '5');
                """);
        return owner;
    }

    private static void assertRefused(TestDatabase database, String statement, String reason) {
        assertThatThrownBy(() -> PracticeDatabase.execute(database, statement)).hasStackTraceContaining(reason);
    }

    private static TestDatabase copy(boolean gitLab) {
        var name = "webhooks_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var migrated = PostgreSQLTestContainer.asOwner(database);
        PostgreSQLTestContainer.migrateDatabase(migrated, "prod");
        NativeOrganization.seed(migrated);
        NativeOrganization.workspaces(migrated, 971901, 971902);
        if (gitLab) NativeOrganization.gitLabConnections(migrated, 971901, 971902);
        return NativeOrganization.bind(migrated);
    }
}
