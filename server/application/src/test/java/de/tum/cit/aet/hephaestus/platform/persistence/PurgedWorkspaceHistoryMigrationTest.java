package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.Scope;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.ui.ConsoleUIService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class PurgedWorkspaceHistoryMigrationTest {
    private static final String CHANGELOG = "-fix-remove-earlier-purged-workspace-rows.xml";

    private static final List<String> STORES = List.of(
            "connection_audit",
            "connection_activity",
            "sync_job",
            "slack_channel_consent_event",
            "work_copy_generation",
            "agent_action",
            "mcp_client_grant",
            "item_event",
            "item");

    @Test
    void shouldDeleteOnlyHistoryOfAlreadyPurgedWorkspaces() throws Exception {
        var owner = beforeUpgrade();
        assertHistory(owner, "11", "12", "13");
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            List<String> counts = new ArrayList<>();
            upgrade(liquibase, counts);
            assertThat(counts)
                    .containsExactlyInAnyOrderElementsOf(STORES.stream()
                            .map(table -> table + " rows=" + ("item".equals(table) ? 2 : 1))
                            .toList());
            assertHistory(owner, "12", "13");
            assertThat(PracticeMigrationFixture.column(owner, "SELECT workspace_id::text FROM connection ORDER BY id"))
                    .containsExactly("11", "12", "13");
            assertThat(PracticeMigrationFixture.column(owner, "SELECT status FROM workspace ORDER BY id"))
                    .containsExactly("PURGED", "ACTIVE", "SUSPENDED");
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT lane_key FROM agent_action WHERE workspace_id IS NULL"))
                    .containsExactly("instance");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .isInstanceOf(LiquibaseException.class)
                    .hasStackTraceContaining("pre-upgrade database backup");
            assertHistory(owner, "12", "13");
        }
    }

    @Test
    void shouldRefuseBeforeClearingAGrantReferenceInTheAuditTrail() throws Exception {
        var owner = beforeUpgrade();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO config_audit_event(workspace_id, actor_kind, actor_account_id, entity_type, entity_id, action,
                    changed_keys, old_value, new_value, occurred_at, mcp_client_grant_id)
                SELECT workspace_id, 'USER', account_id, 'PRACTICE_REVIEW_SETTINGS', 'settings', 'UPDATED',
                    ARRAY['deliveryStatus'], '{}', '{}', now(), id FROM mcp_client_grant WHERE workspace_id = 11
                """);
        assertRefused(owner);
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT workspace_id::text FROM config_audit_event WHERE mcp_client_grant_id IS NOT NULL"))
                .containsExactly("11");
    }

    @Test
    void shouldRefuseBeforeClearingAGrowthPointReference() throws Exception {
        var owner = beforeUpgrade();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO membership(workspace_id, account_id, role) VALUES (11, 14, 'MEMBER');
                INSERT INTO growth_point(id, portable_id, revision, workspace_id, account_id, made_by,
                    identity_key, comparability_class, canonical_item_key, outcome, occurred_week, state, work_ref)
                VALUES (gen_random_uuid(), gen_random_uuid(), 1, 11, 14, 'REVIEW',
                    'team/practice', 'class', repeat('a',64), 'MET', DATE '2026-11-23', 'ACTIVE', 11)
                """);
        assertRefused(owner);
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT work_ref::text FROM growth_point WHERE workspace_id = 11"))
                .containsExactly("11");
    }

    @Test
    void shouldRefuseWhenAReviewStillNeedsAnItem() throws Exception {
        var owner = beforeUpgrade();
        NativePracticeFixture.seedResultParent(owner);
        PracticeMigrationFixture.execute(owner, "UPDATE workspace SET status = 'PURGED' WHERE id = 978001");
        assertRefused(owner);
    }

    private static void assertRefused(TestDatabase owner) throws Exception {
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            List<String> counts = new ArrayList<>();
            assertThatThrownBy(() -> upgrade(liquibase, counts))
                    .isInstanceOf(LiquibaseException.class)
                    .hasStackTraceContaining("retained reference");
            assertThat(counts).hasSameSizeAs(STORES).contains("connection_audit rows=1", "mcp_client_grant rows=1");
        }
        assertHistory(owner, "11", "12", "13");
    }

    private static void upgrade(Liquibase liquibase, List<String> counts) throws Exception {
        var output = new ConsoleUIService() {
            @Override
            public void sendMessage(String message) {
                String prefix = "Workspace cleanup preflight: ";
                if (message.startsWith(prefix)) counts.add(message.substring(prefix.length()));
            }
        };
        Scope.child(
                Map.of(Scope.Attr.ui.name(), output),
                () -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
    }

    private static void assertHistory(TestDatabase owner, String... expected) {
        for (String table : STORES) {
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT DISTINCT workspace_id::text FROM " + table
                                    + " WHERE workspace_id IN (11, 12, 13) ORDER BY 1"))
                    .as(table)
                    .containsExactly(expected);
        }
    }

    private static TestDatabase beforeUpgrade() throws Exception {
        String name = "purged_history_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status) VALUES
                    (11, 'old-space', 'Old', 'old-space', 'ORG', 'PURGED'),
                    (12, 'active-space', 'Active', 'active-space', 'ORG', 'ACTIVE'),
                    (13, 'paused-space', 'Paused', 'paused-space', 'ORG', 'SUSPENDED');
                INSERT INTO account(id, display_name, status) VALUES (14, 'Developer', 'ACTIVE');
                INSERT INTO connection(id, workspace_id, kind, instance_key, state, config)
                    SELECT id, id, 'GITLAB', id::text, 'UNINSTALLED',
                        jsonb_build_object('type', 'GITLAB', 'serverUrl', 'https://gitlab.com', 'gitlabGroupId', id)
                    FROM workspace WHERE id IN (11,12,13);
                INSERT INTO connection_audit(connection_id, workspace_id, event_type, actor_kind)
                    SELECT id, workspace_id, 'DISCONNECTED', 'SYSTEM' FROM connection WHERE id IN (11,12,13);
                INSERT INTO connection_activity(connection_id, workspace_id)
                    SELECT id, workspace_id FROM connection WHERE id IN (11,12,13);
                INSERT INTO sync_job(workspace_id, connection_id, kind, type, trigger_source, status)
                    SELECT workspace_id, id, kind, 'RECONCILIATION', 'MANUAL', 'SUCCEEDED' FROM connection WHERE id IN (11,12,13);
                INSERT INTO slack_channel_consent_event(workspace_id, slack_channel_id, to_state, actor_account_id)
                    SELECT id, 'C1', 'ACTIVE', 14 FROM workspace WHERE id IN (11,12,13);
                INSERT INTO work_copy_generation(workspace_id, copy_lane, account_id, last_generation)
                    SELECT id, 'copy', 14, 1 FROM workspace WHERE id IN (11,12,13);
                INSERT INTO mcp_client_grant(id, workspace_id, account_id, client_id, client_name, redirect_uri,
                    resource, scopes, code_challenge, status, expires_at, created_at)
                    SELECT gen_random_uuid(), id, 14, 'https://client.example/c.json', 'Client', 'http://127.0.0.1/callback',
                        'https://service.example/mcp', 'practices:read', 'challenge', 'ACTIVE', now() + interval '1 hour', now()
                    FROM workspace WHERE id IN (11,12,13);
                INSERT INTO agent_action(id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                    subject_account_id, max_attempts, next_attempt_at, created_at, updated_at)
                    SELECT gen_random_uuid(), ws, 'EMAIL', coalesce(ws::text, 'instance'), gen_random_uuid()::text,
                        'v0:' || gen_random_uuid(), 'ADMITTED', '{}', 14, 1, now(), now(), now()
                    FROM (VALUES (11),(12),(13),(NULL)) AS actions(ws);
                INSERT INTO item(id, workspace_id, kind, source_id)
                    SELECT id, id, 'chat.thread', id FROM workspace WHERE id IN (11,12,13);
                INSERT INTO item(workspace_id, kind, parent_id, path) VALUES (11, 'chat.message', 11, 'reply');
                INSERT INTO item_event(id, workspace_id, item_id, name, item_version, occurred_at, found_by, decided_at)
                    SELECT gen_random_uuid(), id, id, 'chat.thread.completed', 'v1', now(), 'REQUEST', now()
                    FROM workspace WHERE id IN (11,12,13);
                """);
        return owner;
    }
}
