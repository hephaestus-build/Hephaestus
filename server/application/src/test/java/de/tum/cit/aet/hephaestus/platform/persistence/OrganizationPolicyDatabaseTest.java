package de.tum.cit.aet.hephaestus.platform.persistence;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class OrganizationPolicyDatabaseTest {
    private static final Map<String, String> INSTANCE_TABLES = Map.ofEntries(
            entry("databasechangelog", "Liquibase records which changes ran on the database."),
            entry("databasechangeloglock", "Liquibase serializes changes to the database."),
            entry("organization", "Host lookup precedes the selection of an organization."),
            entry("auth_rate_limit_bucket", "The installation limits requests before authentication."),
            entry("catalog_entry", "The installation supplies the practice catalogue."),
            entry("connection_public_address", "The installation publishes one callback address."),
            entry("database_restore", "A restore applies to the whole database."),
            entry("emergency_stop", "The operator can stop the installation."),
            entry("event_publication", "the handler binds the organization before it reads"),
            entry(
                    "organization_erasure",
                    "The receipt outlives its organization. The application has no grant on it, only on the erasure function."),
            entry("fx_rate", "Model costs use the same exchange rates across the installation."),
            entry("github.webhook_redelivery_position", "The redelivery job keeps the app cursor."),
            entry("instance_llm_settings", "The operator sets the model defaults."),
            entry("jwt_signing_key", "The server signs tokens for all hosts."),
            entry("llm_call_pool", "The installation shares capacity between model calls."),
            entry("llm_connection", "The operator registers model providers for the installation."),
            entry("llm_model", "The operator registers the available models."),
            entry("llm_model_price", "A price belongs to a model."),
            entry("privacy_journal_backup_horizon", "The backup horizon covers all organizations."),
            entry("privacy_journal_prune_floor", "The journal has one retention floor."),
            entry("product_feedback_destination", "The installation has one destination for product feedback."),
            entry("provenance_signing_key", "The installation signs its exports."),
            entry("provider_resource_operation", "The installation tracks remote resources after a connection ends."),
            entry("release_activation", "The installation activates one release."),
            entry("restore_barrier", "A restore holds the entire installation."),
            entry("review_history", "The installation records when review history starts."),
            entry("shedlock", "Scheduled jobs coordinate across server replicas."),
            entry("system_secret", "The server protects its own keys."));

    @Test
    void eachApplicationTableHasReadAndWritePoliciesOrAnInstanceReason() {
        var owner =
                PostgreSQLTestContainer.ownerJdbc(TestDatabaseCleanup.createMigratedDatabase("organization_tables"));
        assertThat(unequalPolicies(owner)).isEmpty();
        assertThat(unprotected(owner)).containsExactlyInAnyOrderElementsOf(INSTANCE_TABLES.keySet());
        assertThat(INSTANCE_TABLES.values()).allMatch(reason -> !reason.isBlank());

        owner.execute("""
                CREATE SCHEMA extra_tool;
                CREATE TABLE extra_tool.unknown (value bigint);
                CREATE TABLE forgotten (workspace_id bigint NOT NULL);
                ALTER TABLE forgotten ENABLE ROW LEVEL SECURITY;
                CREATE POLICY too_wide ON forgotten TO hephaestus_app USING (workspace_id=1) WITH CHECK (true);
                CREATE POLICY implicit_check ON forgotten TO hephaestus_app USING (true);
                CREATE TABLE renamed_owner (tenant bigint REFERENCES organization(id));
                DROP POLICY organization_scope ON github.repository;
                DROP POLICY organization_scope ON account_export;
                CREATE POLICY bypass ON sync_job TO hephaestus_app USING (true);
                """);
        assertThat(unequalPolicies(owner)).contains("too_wide", "implicit_check");
        assertThat(unprotected(owner))
                .contains(
                        "extra_tool.unknown",
                        "forgotten",
                        "renamed_owner",
                        "github.repository",
                        "account_export",
                        "sync_job");
    }

    @Test
    void aStopSilencesAllOrganizationsWithoutCopyingTheActorAcrossHosts() {
        var database = TestDatabaseCleanup.createMigratedDatabase("organization_stop");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name) VALUES
                    (1, 'one.example.test', 'One'), (2, 'two.example.test', 'Two'), (3, 'three.example.test', 'Three'),
                    (4, 'four.example.test', 'Four');
                INSERT INTO account (organization_id, id, display_name) VALUES (1, 41, 'Sam');
                INSERT INTO silent_mode (organization_id, engaged, reason) VALUES
                    (1, false, NULL), (2, false, NULL), (3, true, 'Maintenance');
                INSERT INTO public_usage_policy (organization_id) VALUES (1), (2);
                """);
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("SET hephaestus.organization_id = '1'");
            assertThat(jdbc.queryForList("SELECT organization_id FROM silent_mode", Long.class))
                    .containsExactly(1L);
            assertThat(jdbc.update("UPDATE public_usage_policy SET public_usage_allowed = true"))
                    .isOne();
            assertThatThrownBy(() -> jdbc.execute("SELECT public.audit_silent_stop(2, now(), NULL, 'Spoofed')"))
                    .hasRootCauseInstanceOf(SQLException.class)
                    .hasStackTraceContaining("permission denied");
            var stop = "SELECT public.silence_organizations('Stopped', now(), 41, true)";
            assertThatThrownBy(() -> jdbc.queryForObject(stop, Integer.class))
                    .hasRootCauseInstanceOf(SQLException.class)
                    .hasMessageContaining("A restore or an emergency stop must be active.");
            owner.execute("UPDATE emergency_stop SET engaged = true, stopped_at = now()");
            assertThat(jdbc.queryForObject(stop, Integer.class)).isEqualTo(2);
            assertThat(owner.queryForList("""
                    SELECT concat_ws(':', organization_id, reason, changed_by_account_id)
                    FROM silent_mode WHERE engaged ORDER BY organization_id
                    """, String.class))
                    .containsExactly("1:Stopped:41", "2:Stopped", "3:Maintenance", "4");
            var actors = """
                    SELECT concat_ws(':', organization_id, acting_account_id)
                    FROM auth_event WHERE event_type = 'SILENT_MODE_CHANGED' ORDER BY organization_id
                    """;
            assertThat(owner.queryForList(actors, String.class)).containsExactly("1:41", "2");
            var revisions = owner.queryForList("SELECT revision FROM silent_mode", UUID.class);
            assertThat(jdbc.queryForObject(stop, Integer.class)).isZero();
            assertThat(owner.queryForList("SELECT revision FROM silent_mode", UUID.class))
                    .doesNotContainAnyElementsOf(revisions);
            assertThat(owner.queryForList(actors, String.class)).containsExactly("1:41", "2");
        }
    }

    @Test
    void theInstallationWorkerSeesOnlyUnassignedDeliveriesAndCanRouteAnAdoptedInstallation() {
        var database = TestDatabaseCleanup.createMigratedDatabase("installation_events");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name) VALUES (9, 'example.test', 'Example');
                INSERT INTO workspace (id, organization_id, display_name, slug, status, created_at)
                    VALUES (90, 9, 'Example', 'example', 'ACTIVE', now());
                INSERT INTO github.installation (installation_id, account_type, received_at, status, workspace_id)
                    VALUES (91, 'USER', now(), 'ADOPTED', 90), (92, 'USER', now(), 'PENDING', NULL);
                INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, config,
                                        origin, server_url, github_installation_id)
                    VALUES (10, 90, 'GITHUB', 'fixture', 'ACTIVE', '{"mode":"GITHUB_APP"}',
                            'https://github.com', 'https://github.com', 92);
                INSERT INTO provider_event (id, organization_id, provider, subject, scope_key, delivery_key,
                                            payload, state, attempt, failures, lease_epoch)
                    VALUES (1, NULL, 'github', 'github.?.?.installation', 'installation:github.?.?', 'first', '', 'QUEUED', 0, 0, 0),
                           (2, 9, 'github', 'github.?.?.installation', 'installation:github.?.?', 'first', '', 'QUEUED', 0, 0, 0);
                """);
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            var bind = "SELECT public.bind_github_installation(92, 123, 'USER', 90)";
            assertThat(jdbc.queryForObject(bind, Boolean.class)).isFalse();
            var workspace = "SELECT public.runtime_workspace_organization(90)";
            assertThat(jdbc.queryForObject(workspace, Long.class)).isNull();
            jdbc.execute("SET hephaestus.runtime_callback = 'on'");
            assertThat(jdbc.queryForObject(workspace, Long.class)).isEqualTo(9L);
            jdbc.execute("RESET hephaestus.runtime_callback");
            var route = "SELECT public.github_installation_organization(91)";
            assertThat(jdbc.queryForObject(route, Long.class)).isNull();
            assertThat(jdbc.queryForList("SELECT id FROM provider_event", Long.class))
                    .isEmpty();
            jdbc.execute("SET hephaestus.installation_worker = 'on'");
            assertThat(jdbc.queryForObject(route, Long.class)).isEqualTo(9L);
            assertThat(jdbc.queryForList("SELECT id FROM provider_event", Long.class))
                    .containsExactly(1L);
            jdbc.update(
                    "INSERT INTO provider_event_step (event_id, step_name, processed_at) VALUES (1, 'record', now())");
            jdbc.execute("SET hephaestus.organization_id = '9'");
            assertThat(jdbc.queryForObject(route, Long.class)).isNull();
            assertThat(jdbc.queryForList("SELECT id FROM provider_event", Long.class))
                    .containsExactly(2L);
            var requests = "SELECT installation_id FROM github.installation ORDER BY installation_id";
            assertThat(jdbc.queryForList(requests, Long.class)).containsExactly(91L);
            assertThat(jdbc.queryForObject(bind, Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject(bind, Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject(
                            "SELECT public.bind_github_installation(92, 124, 'USER', 90)", Boolean.class))
                    .isFalse();
            assertThat(jdbc.queryForList(requests, Long.class)).containsExactly(91L, 92L);
            assertThat(jdbc.queryForList("SELECT event_id FROM provider_event_step", Long.class))
                    .isEmpty();
        }
    }

    @Test
    void sessionAddressesMatchTheWriters() {
        var database = TestDatabaseCleanup.createMigratedDatabase("session_addresses");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name) VALUES (9, 'example.test', 'Example');
                INSERT INTO workspace (id, organization_id, display_name, slug, status, created_at)
                    VALUES (90, 9, 'Example', 'example', 'ACTIVE', now());
                INSERT INTO account (organization_id, id, display_name) VALUES (9, 41, 'Sam');
                """);
        var insert = "INSERT INTO session(address,workspace_id,account_id) VALUES (?,90,?)";
        owner.update(insert, Sessions.shared(123), null);
        owner.update(insert, Sessions.personal(90, 41), 41);
        for (String invalid : List.of(
                "work:123",
                "shared:0",
                "shared:01",
                "shared:-1",
                "shared:1a",
                "shared:10000000000000000000",
                Sessions.personal(90, 42))) {
            assertThatThrownBy(() -> owner.update(insert, invalid, null))
                    .as(invalid)
                    .hasMessageContaining("ck_session_address");
        }
        assertThatThrownBy(() -> owner.update(insert, Sessions.personal(91, 41), 41))
                .hasMessageContaining("ck_session_address");
    }

    private static List<String> unequalPolicies(JdbcTemplate owner) {
        return owner.queryForList("""
                SELECT policyname FROM pg_policies
                WHERE cmd='ALL' AND qual IS DISTINCT FROM with_check
                """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private static List<String> unprotected(JdbcTemplate owner) {
        return owner.queryForList("""
                SELECT""" + OwnSchemas.name("c") + """
                FROM pg_class c
                WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                  AND c.relkind IN ('r','p')
                  -- The parent policy protects a partition only when direct access is closed.
                  AND (NOT c.relispartition OR has_table_privilege('hephaestus_app', c.oid, 'SELECT,INSERT,UPDATE,DELETE'))
                  AND NOT EXISTS (
                      SELECT FROM pg_policy p WHERE p.polrelid=c.oid AND c.relrowsecurity
                      AND p.polname=CASE WHEN c.oid='integration_app'::regclass THEN 'integration_app_owner'
                                         ELSE 'organization_scope' END
                      AND p.polroles=ARRAY['hephaestus_app'::regrole::oid] AND p.polcmd='*'
                      AND p.polqual IS NOT NULL AND p.polwithcheck IS NOT NULL
                      AND (NOT p.polpermissive OR NOT EXISTS (
                          SELECT FROM pg_policy other WHERE other.polrelid=c.oid AND other.oid<>p.oid
                          AND other.polpermissive)))
                """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
    }
}
