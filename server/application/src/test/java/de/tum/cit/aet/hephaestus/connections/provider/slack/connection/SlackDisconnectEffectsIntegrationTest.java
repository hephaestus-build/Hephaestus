package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck.insert;
import static de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck.words;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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
    private JdbcTemplate jdbc;

    @Test
    void shouldEraseExactlyWhatItDeclaresWhenAnAdminDisconnectsSlack() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("slack-effects")));
        long workspaceId = workspace.getId();
        long person = Objects.requireNonNull(persistAccount("Slack admin").getId());
        var slack = new Connection(workspaceId, IntegrationKind.SLACK, new SlackConfig(TEAM, null, null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        slack.setCredentials(new BearerToken("xoxb-effects", null), credentials);
        Connection connection = connections.saveAndFlush(slack);
        long connectionId = Objects.requireNonNull(connection.getId());

        seedChannel(workspaceId);
        UUID conversation = check.seedReview(workspace, person, ThreadEvents.THREAD.value(), threadId(workspaceId));
        check.seedQuestion(conversation, "1700000000.000200", words(workspaceId));
        seedDirectMessages(workspaceId, person);
        insert(
                "slack_personal_context_grant",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "account_id",
                        person,
                        "connection_id",
                        connectionId,
                        "team_id",
                        TEAM,
                        "slack_user_id",
                        "UEFFECTS",
                        "generation",
                        1,
                        "terms_version",
                        1));
        check.seedSync(workspaceId, connectionId, IntegrationKind.SLACK);

        var tables = DisconnectErasureCheck.derivedTables();
        tables.put(Erased.MESSAGES, Set.of("slack_message", "slack_thread"));
        tables.put(Erased.CHANNELS, Set.of("slack_monitored_channel"));
        tables.put(Erased.CONTEXT_PERMISSIONS, Set.of("slack_personal_context_grant"));
        tables.put(
                Erased.DIRECT_MESSAGES,
                Set.of(
                        "conversation_entry",
                        "provider_event",
                        "provider_event_step",
                        "agent_action",
                        "mentor_source",
                        "mentor_event",
                        "mentor_request",
                        "mentor_attempt",
                        "mentor_attempt_basis",
                        "mentor_attempt_basis_edge",
                        "mentor_effect",
                        "mentor_place",
                        "mentor_message",
                        "reply_coverage"));
        var kept = DisconnectErasureCheck.keptEverywhere(workspaceId);
        kept.put(
                Kept.MESSAGE_CHOICES,
                "SELECT count(*) FROM slack_participant_consent WHERE workspace_id = " + workspaceId);
        kept.put(Kept.OTHER_RESULTS, check.seedOtherReview(workspace, person, "scm.pull_request"));
        kept.put(
                Kept.CHANNEL_HISTORY,
                "SELECT count(*) FROM slack_channel_consent_event WHERE workspace_id = " + workspaceId);

        check.verify(connection, strategy, false, person, tables, kept);
    }

    private void seedChannel(long workspaceId) {
        var slack = new SlackThreadTestSupport(jdbc);
        slack.seedChannel(workspaceId, TEAM, CHANNEL, "ACTIVE");
        slack.seedThread(workspaceId, CHANNEL, TS, TS, 1, "{}");
        slack.seedMessage(workspaceId, TEAM, CHANNEL, TS, TS, words(workspaceId));
        insert(
                "slack_participant_consent",
                Map.of("workspace_id", workspaceId, "slack_user_id", "UEFFECTS", "ingestion_opted_out", true));
        insert(
                "slack_channel_consent_event",
                Map.of(
                        "id",
                        Unique.id(),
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
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM slack_thread WHERE workspace_id = ? AND slack_channel_id = ?",
                Long.class,
                workspaceId,
                CHANNEL));
    }

    /**
     * A question in a direct message with its delivery, its waiting reply and its place. Row-level security hides the
     * question's rows from the application role, so the table owner writes them.
     */
    private void seedDirectMessages(long workspaceId, long person) {
        jdbc.update("""
                INSERT INTO provider_event (
                    workspace_id, provider, subject, scope_key, delivery_key, headers, payload,
                    state, attempt, failures, lease_epoch, available_at, ended_at)
                VALUES (?, 'slack', 'slack.TEFFECTS.DEFFECTS.message_im', 'effects', 'effects-receipt',
                    jsonb_build_object(CAST(? AS text), 'MENTOR'), ''::bytea, 'DONE', 0, 0, 0, now(), now())
                """, workspaceId, ProviderEvent.PRODUCER);
        UUID action = UUID.randomUUID();
        insert(
                "agent_action",
                Map.of(
                        "id",
                        action,
                        "workspace_id",
                        workspaceId,
                        "kind",
                        "SLACK_NOTICE",
                        "lane_key",
                        "effects:" + action,
                        "idempotency_key",
                        "effects:" + action,
                        "delivery_key",
                        "effects:" + action,
                        "state",
                        "PROPOSED",
                        "max_attempts",
                        3,
                        "payload",
                        "{\"text\":\"" + words(workspaceId) + "\"}"));
        JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
        UUID source = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind)
                VALUES (?, ?, 7, ?, 'DEFFECTS', '1700000000.000200', 'MENTOR', '1700000000.000100', 'LIVE', 'SLACK',
                    'PERSONAL')
                """, source, person, workspaceId);
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, owner_kind)
                VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'T1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'provider-event:1', 'PERSONAL')
                """, request, person, source);
        UUID place = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_place(id, account_id, kind, workspace_id, binding_id, container_id, created_at)
                VALUES (?, ?, 'SLACK_DM', ?, 7, 'DEFFECTS', now())
                """, place, person, workspaceId);
        owner.update("""
                INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, text, created_at)
                VALUES (?, ?, ?, 'QUESTION', ?, ?, ?, now())
                """, UUID.randomUUID(), person, place, "event-" + request, request, words(workspaceId));
    }
}
