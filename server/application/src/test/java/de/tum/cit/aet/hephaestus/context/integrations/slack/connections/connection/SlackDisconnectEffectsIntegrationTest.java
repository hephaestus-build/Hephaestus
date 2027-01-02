package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import static de.tum.cit.aet.hephaestus.context.connections.connection.DisconnectErasureCheck.WORDS;
import static de.tum.cit.aet.hephaestus.context.connections.connection.DisconnectErasureCheck.insert;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.DisconnectErasureCheck;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** What the admin reads before a Slack disconnect is what the disconnect does. */
class SlackDisconnectEffectsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String TEAM = "TEFFECTS";
    private static final String CHANNEL = "CEFFECTS";
    private static final String TS = "1700000000.000100";

    @Autowired
    private DisconnectErasureCheck check;

    @Autowired
    private SlackConnectionStrategy strategy;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Test
    void shouldEraseExactlyWhatItDeclaresWhenAnAdminDisconnectsSlack() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("slack-effects"));
        long workspaceId = workspace.getId();
        long person = Objects.requireNonNull(persistAccount("Slack admin").getId());
        var slack = ConnectionFixtures.slack(workspaceId, new SlackConfig(TEAM, null, null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        slack.setCredentials(new BearerToken("xoxb-effects", null), credentials);
        Connection connection = connections.saveAndFlush(slack);
        long connectionId = Objects.requireNonNull(connection.getId());

        seedChannel(workspaceId, connectionId);
        check.seedReview(workspace, person, ThreadEvents.THREAD.value(), threadId(workspaceId), connectionId);
        seedDirectMessages(workspaceId, person, connectionId);
        insert(
                "slack.direct_message_grant",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "account_id",
                        person,
                        "connection_id",
                        connectionId,
                        "slack_user_id",
                        "UEFFECTS"));
        insert(
                "slack.team_member",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "connection_id",
                        connectionId,
                        "slack_team_id",
                        TEAM,
                        "slack_user_id",
                        "UEFFECTS",
                        "guest",
                        false));
        check.seedSync(workspaceId, connectionId, IntegrationKind.SLACK);

        var tables = DisconnectErasureCheck.derivedTables();
        tables.put(Erased.MESSAGES, Set.of("slack.message", "slack.thread", "item_connection"));
        tables.put(Erased.CHANNELS, Set.of("slack.channel", "slack.team_member"));
        tables.put(Erased.CONTEXT_PERMISSIONS, Set.of("slack.direct_message_grant"));
        tables.put(
                Erased.DIRECT_MESSAGES,
                Set.of("provider_event", "provider_event_step", "agent_action", "personal_message_place"));
        var kept = DisconnectErasureCheck.keptEverywhere();
        kept.put(Kept.MESSAGE_CHOICES, "SELECT count(*) FROM slack.participant_consent");
        kept.put(Kept.OTHER_CHECKS, check.seedOtherReview(workspace, person, "github.pull_request"));
        kept.put(Kept.CHANNEL_HISTORY, "SELECT count(*) FROM slack.channel_consent_event");

        check.verify(connection, strategy, false, person, tables, kept);
    }

    private void seedChannel(long workspaceId, long connectionId) {
        var slack = new SlackThreadTestSupport(fixtureRows, connectionId);
        slack.seedChannel(workspaceId, TEAM, CHANNEL, "ACTIVE");
        slack.seedThread(workspaceId, CHANNEL, TS, TS, 1, "{}");
        slack.seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, WORDS);
        insert(
                "slack.participant_consent",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "slack_team_id",
                        TEAM,
                        "slack_user_id",
                        "UEFFECTS",
                        "ingestion_opted_out",
                        true));
        insert(
                "slack.channel_consent_event",
                Map.of(
                        "id",
                        880_101L,
                        "workspace_id",
                        workspaceId,
                        "slack_channel_id",
                        CHANNEL,
                        "to_state",
                        "ACTIVE",
                        "reason",
                        "The team agreed"));
    }

    private long threadId(long workspaceId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM slack.thread WHERE workspace_id = ? AND slack_channel_id = ?",
                Long.class,
                workspaceId,
                CHANNEL));
    }

    /** A direct message, its address, and a pending Slack action. */
    private void seedDirectMessages(long workspaceId, long person, long connectionId) {
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspaceId,
                rows -> rows.update("""
                INSERT INTO personal_message_place
                    (id, workspace_id, account_id, connection_id, channel, sender, native_id, revision)
                VALUES (?, ?, ?, ?, 'DEFFECTS', 'UEFFECTS', ?, ?)
                """, UUID.randomUUID(), workspaceId, person, connectionId, TS, TS));
        fixtureRows.update("""
                INSERT INTO provider_event (
                    workspace_id, provider, subject, scope_key, delivery_key, payload,
                    state, attempt, failures, lease_epoch, available_at)
                VALUES (?, 'slack', 'slack.TEFFECTS.DEFFECTS.message_im', 'effects', 'effects-receipt',
                    convert_to('{}', 'UTF8'), 'QUEUED', 0, 0, 0, now())
                """, workspaceId);
        UUID action = UUID.randomUUID();
        String key = "effects:" + action;
        fixtureRows.update("""
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, wanted,
                    seen, max_attempts, payload, created_at, updated_at, next_attempt_at)
                VALUES (?, ?, 'SLACK_NOTICE', ?, ?, ?, 'ADMITTED', 'PRESENT', 'NOTHING', 3,
                    jsonb_build_object('text', CAST(? AS text)), now(), now(), now())
                """, action, workspaceId, key, key, key, WORDS);
    }
}
