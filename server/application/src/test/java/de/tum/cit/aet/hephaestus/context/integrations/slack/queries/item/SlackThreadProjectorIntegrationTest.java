package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.LeftOutWords;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageEvents;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Conversation-projector firewall + tombstone/edit integration tests (Testcontainers — the participant
 * union rides a real Postgres {@code bigint[]}/GIN column and {@code = ANY(...)}). Deterministic: rows are seeded
 * with distinct workspace ids per test, so no shared-container bleed. Proves the single privacy invariant — a
 * non-participant never sees a thread — and the consent gate + tombstone/edit projection.
 */
class SlackThreadProjectorIntegrationTest extends BaseIntegrationTest {

    private SlackThreadProjector projector;

    @Autowired
    private SlackMessageRepository messageRepository;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Test
    @Transactional("fixtureTransactionManager")
    void sameChannelAndTimestampOnAnotherTeamCannotChangeTheOriginalThread() {
        long ws = newWorkspace();
        String team = "T" + ws;
        long second = newWorkspace();
        String otherTeam = "T" + second;
        for (long workspace : List.of(ws, second)) {
            String id = "T" + workspace;
            seedChannel(workspace, "C1", "ACTIVE");
            assertThat(messageRepositoryRows.insertIfAbsent(workspace, id, "C1", "100.0", null, "U1", null, "original"))
                    .isOne();
            support.seedThread(workspace, "C1", "100.0", "100.0", 1, "{}");
        }
        assertThat(messageRepositoryRows.applyEdit(second, otherTeam, "C1", "100.0", "edited", Instant.now()))
                .isOne();
        messageRepositoryRows.tombstone(second, otherTeam, "C1", "100.0", Instant.now());
        long deleted =
                messageRepositoryRows.findIdOf(second, otherTeam, "C1", "100.0").orElseThrow();
        long other = threadsRows.lockForMessage(second, deleted).orElseThrow();
        assertThat(threadsRows.recount(second, other)).isOne();
        assertThat(threadsRows
                        .findByWorkspaceIdAndId(second, other)
                        .orElseThrow()
                        .getMessageCount())
                .isZero();
        assertThat(threadsRows
                        .findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(ws, team, "C1", "100.0")
                        .orElseThrow()
                        .getMessageCount())
                .isOne();
        assertThat(fixtureRows.queryForObject(
                        "SELECT text FROM slack.message WHERE workspace_id=? AND slack_team_id=?",
                        String.class,
                        ws,
                        team))
                .isEqualTo("original");
    }

    private long newWorkspace() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("projector-" + UUID.randomUUID()));
        connect(workspace);
        return workspace.getId();
    }

    private void connect(Workspace workspace) {
        var connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T" + workspace.getId(), null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
    }

    private SlackThreadTestSupport support;

    @Autowired
    private PeopleRegistry people;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private SlackThreadRepository threads;

    private SlackMessageRepository messageRepositoryRows;
    private SlackMonitoredChannelRepository channelsRows;
    private SlackThreadRepository threadsRows;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMessageRepository messageRepository,
            SlackMonitoredChannelRepository channels,
            SlackThreadRepository threads,
            MessageTeams slackConnections,
            SlackThreadProjector projector) {
        messageRepositoryRows = fixtures.asWorkspaceCaller(messageRepository);
        channelsRows = fixtures.asWorkspaceCaller(channels);
        threadsRows = fixtures.asWorkspaceCaller(threads);
        this.slackConnections = fixtures.asWorkspaceCaller(slackConnections);
        this.projector = fixtures.asWorkspaceCaller(projector);
    }

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PersonDataCopyRecorder personCopies;

    private MessageTeams slackConnections;

    @Autowired
    private AccountIdentityQuery accountIdentities;

    @Autowired
    private People accounts;

    @Autowired
    private SlackParticipantConsentGate participantConsent;

    /** An account that holds a Slack identity in the workspace's team, as ingest links a human sender. */
    private long slackMember(long workspaceId, String subject) {
        long provider = providers.resolveServerId("SLACK", "https://slack.com");
        return people.ensureHuman(new PersonIdentity(provider, subject, "T" + workspaceId), subject)
                .requireAccountId();
    }

    @BeforeEach
    void setUpSourceFixtures() {
        support = new SlackThreadTestSupport(fixtureRows);
    }

    private void seedChannel(long workspaceId, String channelId, String consentState) {
        new SlackThreadTestSupport(
                        fixtureRows,
                        slackConnections
                                .findActive(workspaceId)
                                .orElseThrow()
                                .connection()
                                .connectionId())
                .seedChannel(workspaceId, "T" + workspaceId, channelId, consentState);
    }

    /** Seed a thread aggregate with an explicit participant member-id set (text array literal → bigint[]). */
    private void seedThread(
            long workspaceId, String channelId, String threadTs, String lastTs, String participantArrayLiteral) {
        support.seedThread(workspaceId, channelId, threadTs, lastTs, 1, participantArrayLiteral);
    }

    private void seedMessage(long workspaceId, String channelId, String ts, @Nullable String threadTs, String text) {
        support.seedMessage(workspaceId, "T" + workspaceId, channelId, ts, threadTs, text);
    }

    @Autowired
    private Integration<Void, Void, SlackMessageEvents.Delivery, SlackAccess.Scope> slack;

    @Test
    void shouldRequireCurrentMembershipAndConsentForEveryRead(@Autowired SlackAccess access) {
        long workspace = newWorkspace();
        var team = "T" + workspace;
        var source = slackConnections.findActive(workspace).orElseThrow().connection();
        long connection = source.connectionId();
        long account = slackMember(workspace, "U1");
        String root = SlackTs.ofInstant(Instant.now().minusSeconds(10));
        seedChannel(workspace, "C1", "ACTIVE");
        var item = support.seedThread(workspace, "C1", root, root, 1, "{" + account + "}");
        seedMessage(workspace, "C1", root, null, "Ship the smaller change");
        var request = new Request("VIEW", Set.of("messages"));
        var grants = mock(ItemReads.Grants.class);
        when(grants.check(request))
                .thenReturn(new Reader(
                        workspace,
                        connection,
                        account,
                        "https://slack.com",
                        new ConnectionVersion(source.lifecycleGeneration(), source.credentialGeneration()),
                        Set.of("U1")));
        var reader = new ItemReads<>(grants, slack.access(), slack.read());
        String id = Long.toString(item.itemId());
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace,
                bound -> bound.update(
                        "INSERT INTO slack.team_member(workspace_id,connection_id,slack_team_id,slack_user_id,guest) VALUES (?,?,?,'U1',false)",
                        workspace,
                        connection,
                        team));
        fixtureRows.update(
                "UPDATE slack.channel SET team_members_complete=true WHERE workspace_id=? AND connection_id=?",
                workspace,
                connection);
        assertThat(reader.get(request, id)).isEmpty();
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace,
                bound -> bound.update(
                        "INSERT INTO slack.channel_member(workspace_id,connection_id,slack_team_id,slack_channel_id,slack_user_id) VALUES (?,?,?,'C1','U1')",
                        workspace,
                        connection,
                        team));
        assertThat(reader.count(request)).isZero();
        fixtureRows.update(
                "UPDATE slack.channel SET members_complete=true WHERE workspace_id=? AND connection_id=?",
                workspace,
                connection);
        assertThat(reader.count(request)).isOne();
        assertThat(reader.get(request, id)).isPresent();
        var destination = new SlackAccess.Selection(
                item.itemId(),
                providers.resolveServerId("SLACK", "https://slack.com"),
                team,
                "C1",
                root,
                root,
                false,
                true);
        assertThat(access.audience(workspace, connection, destination, "BOT").accounts())
                .contains(Set.of(account));
        for (boolean guest : List.of(true, false)) {
            WorkspaceTestFixtures.inWorkspace(
                    fixtureRows,
                    workspace,
                    bound -> bound.update(
                            "UPDATE slack.team_member SET guest=? WHERE workspace_id=? AND connection_id=?",
                            guest,
                            workspace,
                            connection));
            assertThat(access.audience(workspace, connection, destination, "BOT")
                            .accounts()
                            .isEmpty())
                    .isEqualTo(guest);
        }
        // Only a confirmed announcement makes a channel active, so this state alone opens its threads to a member.
        for (var state : ConsentState.values()) {
            fixtureRows.update(
                    "UPDATE slack.channel SET consent_state=? WHERE workspace_id=? AND connection_id=?",
                    state.name(),
                    workspace,
                    connection);
            assertThat(reader.count(request)).as(state.name()).isEqualTo(state == ConsentState.ACTIVE ? 1 : 0);
        }
        fixtureRows.update(
                "UPDATE slack.channel SET consent_state='ACTIVE' WHERE workspace_id=? AND connection_id=?",
                workspace,
                connection);
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace,
                bound -> bound.update(
                        "DELETE FROM slack.channel_member WHERE workspace_id=? AND connection_id=?",
                        workspace,
                        connection));
        assertThat(reader.list(request, 0, 10)).isEmpty();
        fixtureRows.update(
                "UPDATE slack.channel SET is_public=true WHERE workspace_id=? AND connection_id=?",
                workspace,
                connection);
        assertThat(reader.count(request)).isOne();
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace,
                bound -> bound.update(
                        "UPDATE slack.team_member SET guest=true WHERE workspace_id=? AND connection_id=?",
                        workspace,
                        connection));
        assertThat(reader.get(request, id)).isEmpty();
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace,
                bound -> bound.update(
                        "UPDATE slack.team_member SET guest=false WHERE workspace_id=? AND connection_id=?",
                        workspace,
                        connection));
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace,
                bound -> bound.update(
                        "DELETE FROM slack.team_member WHERE workspace_id=? AND connection_id=?",
                        workspace,
                        connection));
        assertThat(reader.get(request, id)).isEmpty();
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                workspace,
                bound -> bound.update(
                        "INSERT INTO slack.team_member(workspace_id,connection_id,slack_team_id,slack_user_id,guest) VALUES (?,?,?,'U1',false)",
                        workspace,
                        connection,
                        team));
        assertThat(reader.get(request, id)).isEmpty();
        fixtureRows.update(
                "UPDATE slack.channel SET team_members_complete=true WHERE workspace_id=? AND connection_id=?",
                workspace,
                connection);
        assertThat(reader.get(request, id)).isPresent();
    }

    private ArrayNode conversations(ObjectNode payload) {
        return (ArrayNode) payload.get("conversations");
    }

    @Test
    void shouldExcludeAnErasedNativeAuthorFromEveryProjectionWithoutAliasingAnotherSlackTeam() {
        long workspace = newWorkspace();
        long otherWorkspace = newWorkspace();
        seedChannel(workspace, "C1", "ACTIVE");
        seedChannel(otherWorkspace, "C1", "ACTIVE");
        long member = slackMember(workspace, "U100");
        seedThread(workspace, "C1", "100.0", "100.1", "{" + member + "}");
        seedMessage(workspace, "C1", "100.0", null, "suppressed root");
        seedMessage(workspace, "C1", "100.1", "100.0", "other participant reply");
        seedMessage(otherWorkspace, "C1", "200.0", null, "same native user in another team");
        fixtureRows.update(
                "UPDATE slack.message SET author_slack_user_id='UPRIVACYTARGET' WHERE workspace_id=? AND"
                        + " slack_ts='100.0'",
                workspace);
        fixtureRows.update(
                "UPDATE slack.message SET author_slack_user_id='UPRIVACYTARGET' WHERE" + " workspace_id=?",
                otherWorkspace);
        long serverId = providers.resolveServerId("SLACK", "https://slack.com");
        databaseTestUtils.erase(serverId, "UPRIVACYTARGET", "T" + workspace);
        var captured = new ArrayList<ObjectNode>();
        projector.forEachWorkspaceMessage(workspace, captured::add);
        assertThat(captured)
                .singleElement()
                .satisfies(record -> assertThat(record.path("text").asString()).isEqualTo("other participant reply"));
        assertThat(projector.isMessageReadable(workspace, "C1", "100.0")).isFalse();
        assertThat(projector.isMessageReadable(otherWorkspace, "C1", "200.0")).isTrue();
        var audience = conversations(payload(workspace, member));
        assertThat(audience).singleElement().satisfies(thread -> {
            assertThat(thread.path("messageCount").asInt()).isZero();
            assertThat(thread.path("messages")).isEmpty();
            assertThat(thread.path("truncated").asBoolean()).isTrue();
        });
        var withheldThread = projector.threadPayload(workspace, "T" + workspace, "C1", "100.0");
        assertThat(withheldThread.path("messages")).isEmpty();
        assertThat(projector.threadReadability(workspace, "T" + workspace, "C1", "100.0"))
                .isEqualTo(ThreadProjection.ThreadReadability.CONSENT_NOT_ACTIVE);
    }

    @Test
    void shouldStreamOnlyCurrentPermittedWorkspaceMessages() {
        long workspace = newWorkspace();
        long otherWorkspace = newWorkspace();
        seedChannel(workspace, "C1", "ACTIVE");
        seedChannel(workspace, "C2", "REVOKED");
        seedChannel(otherWorkspace, "C1", "ACTIVE");
        seedMessage(workspace, "C1", "1704067200.0", null, "permitted");
        seedMessage(workspace, "C1", "1704067201.0", null, "deleted");
        seedMessage(workspace, "C2", "1704067202.0", null, "revoked");
        seedMessage(otherWorkspace, "C1", "1704067203.0", null, "foreign");
        messageRepositoryRows.tombstone(workspace, "T" + workspace, "C1", "1704067201.0", Instant.now());
        var captured = new ArrayList<ObjectNode>();
        projector.forEachWorkspaceMessage(workspace, captured::add);
        assertThat(captured).singleElement().satisfies(record -> {
            assertThat(record.path("text").asString()).isEqualTo("permitted");
            assertThat(record.path("month").asString()).isEqualTo("2024-01");
            assertThat(record.path("synced_at").asString()).isNotBlank();
        });
        assertThat(projector.isMessageReadable(workspace, "C1", "1704067200.0")).isTrue();
        fixtureRows.update(
                "UPDATE slack.channel SET consent_state='REVOKED' WHERE workspace_id=? AND" + " slack_channel_id='C1'",
                workspace);
        assertThat(projector.isMessageReadable(workspace, "C1", "1704067200.0")).isFalse();
        captured.clear();
        projector.forEachWorkspaceMessage(workspace, captured::add);
        assertThat(captured).isEmpty();
    }

    @Test
    void shouldWithholdAThreadWhoseTurnARestoreLeftWithoutWordsUntilItsWordsAreStoredAgain() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        seedThread(ws, "C1", "300.0", "300.5", "{100}");
        seedMessage(ws, "C1", "300.0", null, "root");
        seedMessage(ws, "C1", "300.5", "300.0", "Words before the edit");
        long edited = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM slack.message WHERE workspace_id = ? AND slack_ts = '300.5'", Long.class, ws));
        assertThat(messageRepositoryRows.eraseEditedText(ws, edited)).isEqualTo(1);

        assertThat(projector.threadReadability(ws, "T" + ws, "C1", "300.0"))
                .isEqualTo(ThreadProjection.ThreadReadability.WORDS_ERASED);
        assertThat(projector.threadPayload(ws, "T" + ws, "C1", "300.0").get("messages"))
                .as("never an empty reply under its author's name")
                .isEmpty();

        // The next history read stores Slack's words, and the thread reads again.
        messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "300.5", "Words after the edit", Instant.now());
        assertThat(projector.threadReadability(ws, "T" + ws, "C1", "300.0"))
                .isEqualTo(ThreadProjection.ThreadReadability.READABLE);
    }

    @Test
    void shouldSayTheConversationsAreUnknownForAnAccountWithoutASlackIdentityInTheWorkspacesTeam() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        long elsewhere = slackMember(newWorkspace(), "U100");

        ObjectNode payload = payload(ws, elsewhere);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("reason").asString()).contains("unknown, not none");
        assertThat(payload.has("conversations")).isFalse();
    }

    @Test
    @DisplayName("participant firewall: a non-participant never sees the thread; a participant does")
    void participantFirewall() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        // Thread's participants are members 100 and 101 only.
        long member = slackMember(ws, "U100");
        long other = slackMember(ws, "U101");
        long outsider = slackMember(ws, "U999");
        seedThread(ws, "C1", "100.0", "100.5", "{" + member + "," + other + "}");
        seedMessage(ws, "C1", "100.0", null, "root");
        seedMessage(ws, "C1", "100.5", "100.0", "reply");

        // A participant sees the whole thread…
        ObjectNode forMember = payload(ws, member);
        assertThat(conversations(forMember)).hasSize(1);
        assertThat(conversations(forMember).get(0).get("messages")).hasSize(2);

        // …a workspace peer who never took part sees NOTHING.
        ObjectNode forOutsider = payload(ws, outsider);
        assertThat(conversations(forOutsider)).isEmpty();
        assertThat(forOutsider.get("totalThreads").asInt()).isZero();
    }

    @Test
    @DisplayName("consent gate: a participant of a non-ACTIVE channel's thread sees nothing")
    void consentGateHidesNonActiveChannels() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "PENDING");
        long member = slackMember(ws, "U100");
        seedThread(ws, "C1", "100.0", "100.0", "{" + member + "}");
        seedMessage(ws, "C1", "100.0", null, "root");

        assertThat(conversations(payload(ws, member))).isEmpty();

        // Revoking a formerly-active channel also drops it out immediately.
        long ws2 = newWorkspace();
        seedChannel(ws2, "C2", "REVOKED");
        long member2 = slackMember(ws2, "U100");
        seedThread(ws2, "C2", "200.0", "200.0", "{" + member2 + "}");
        seedMessage(ws2, "C2", "200.0", null, "root");
        assertThat(conversations(payload(ws2, member2))).isEmpty();
    }

    @Test
    @DisplayName("tenant isolation: a participant id shared across workspaces sees only its own workspace's thread")
    void workspaceIsolation() {
        long wsA = newWorkspace();
        long wsB = newWorkspace();
        seedChannel(wsA, "C1", "ACTIVE");
        long member = slackMember(wsA, "U100");
        seedThread(wsA, "C1", "100.0", "100.0", "{" + member + "}");
        seedMessage(wsA, "C1", "100.0", null, "A-only");
        seedChannel(wsB, "C1", "ACTIVE");
        seedThread(wsB, "C1", "100.0", "100.0", "{" + member + "}");
        seedMessage(wsB, "C1", "100.0", null, "B-only");

        ObjectNode forA = payload(wsA, member);
        assertThat(conversations(forA)).hasSize(1);
        assertThat(conversations(forA).get(0).get("messages").get(0).get("text").asString())
                .isEqualTo("A-only");
    }

    @Test
    @DisplayName("tombstone + edit: a deleted message drops out; an edited message shows its new text and edited flag")
    void tombstoneAndEditProjection() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        long member = slackMember(ws, "U100");
        seedThread(ws, "C1", "100.0", "100.5", "{" + member + "}");
        seedMessage(ws, "C1", "100.0", null, "root will be edited");
        seedMessage(ws, "C1", "100.5", "100.0", "reply will be deleted");

        // Edit the root, tombstone the reply (both via the scoped repository writes the ingest path drives).
        assertThat(messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "100.0", "root EDITED", Instant.now()))
                .isEqualTo(1);
        assertThat(messageRepositoryRows.tombstone(ws, "T" + ws, "C1", "100.5", Instant.now()))
                .isEqualTo(1);

        ObjectNode payload = payload(ws, member);
        ArrayNode messages = (ArrayNode) conversations(payload).get(0).get("messages");

        // Only the surviving (edited) root remains; the tombstoned reply is gone.
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).get("text").asString()).isEqualTo("root EDITED");
        assertThat(messages.get(0).get("edited").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("ordered edit: an older or redelivered edit never replaces a later one")
    void olderEdit_keepsTheLaterText() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        seedMessage(ws, "C1", "100.0", null, "original");
        Instant first = Instant.parse("2026-10-26T10:00:00Z");
        Instant second = first.plusSeconds(60);

        assertThat(messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "100.0", "first edit", first))
                .isEqualTo(1);
        assertThat(messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "100.0", "second edit", second))
                .isEqualTo(1);
        assertThat(messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "100.0", "first edit", first))
                .isZero();
        assertThat(messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "100.0", "second edit", second))
                .isZero();

        assertThat(fixtureRows.queryForObject(
                        "SELECT text FROM slack.message WHERE workspace_id = ? AND slack_channel_id = ? AND slack_ts ="
                                + " ?",
                        String.class,
                        ws,
                        "C1",
                        "100.0"))
                .isEqualTo("second edit");
    }

    @Test
    @DisplayName("durable tombstone: a delete arriving before its base insert cannot be resurrected by the reorder")
    void tombstoneBeforeInsert_isNotResurrected() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");

        // provider inbox reorder: the message_deleted for ts 100.9 is processed BEFORE its base insert (e.g. the insert
        // was NAK'd and redelivered later). The durable upsert writes a contentless tombstone for that ts.
        assertThat(messageRepositoryRows.tombstone(ws, "T" + ws, "C1", "100.9", Instant.now()))
                .isEqualTo(1);

        // The reordered base insert now arrives — ON CONFLICT DO NOTHING must NOT bring the deleted content back.
        assertThat(messageRepositoryRows.insertIfAbsent(
                        ws, "T" + ws, "C1", "100.9", "100.0", "U1", null, "resurrected?"))
                .isZero();

        // The row stays a contentless tombstone: text NULL, deleted_at set.
        Map<String, @Nullable Object> row = fixtureRows.queryForMap(
                "SELECT text, deleted_at FROM slack.message WHERE workspace_id = ? AND slack_channel_id = ? AND"
                        + " slack_ts = ?",
                ws,
                "C1",
                "100.9");
        assertThat(row.get("text")).isNull();
        assertThat(row.get("deleted_at")).isNotNull();
    }

    @Test
    @DisplayName("durable edit: an edit arriving before its base insert re-ingests the EDITED text; the reordered base"
            + " insert cannot clobber it")
    void editBeforeInsert_isDurable() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        long member = slackMember(ws, "U100");
        seedThread(ws, "C1", "100.0", "100.9", "{" + member + "}");

        // provider inbox reorder: message_changed for ts 100.9 is processed BEFORE its base insert. The scoped UPDATE
        // finds
        // no row (returns 0) and the row is genuinely absent — the durability primitive the service branches on.
        assertThat(messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "100.9", "EDITED body", Instant.now()))
                .isZero();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(ws, "C1", "100.9"))
                .isFalse();

        // The service's durable branch re-ingests the EDITED body (through the full consent stack) and stamps
        // edited_at.
        assertThat(messageRepositoryRows.insertIfAbsent(
                        ws, "T" + ws, "C1", "100.9", "100.0", "U1", null, "EDITED body"))
                .isEqualTo(1);
        assertThat(messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "100.9", "EDITED body", Instant.now()))
                .isEqualTo(1);

        // The reordered base insert now arrives carrying the ORIGINAL text — ON CONFLICT DO NOTHING must NOT clobber
        // the durably-stored edited body (this is the invariant that fails if edits regress to lossy).
        assertThat(messageRepositoryRows.insertIfAbsent(
                        ws, "T" + ws, "C1", "100.9", "100.0", "U1", null, "original base text"))
                .isZero();

        // The projector shows the edited text with the edited flag set — the edit survived the reorder.
        ObjectNode payload = payload(ws, member);
        ArrayNode messages = (ArrayNode) conversations(payload).get(0).get("messages");
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).get("text").asString()).isEqualTo("EDITED body");
        assertThat(messages.get(0).get("edited").asBoolean()).isTrue();
    }

    @Test
    void shouldMarkOnlyTheRefusingAuthorsTurnWhenAMessageArrivesWhileTheThreadIsRead() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        long refusing = slackMember(ws, "U2");
        fixtureRows.update("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", refusing);
        seedMessage(ws, "C1", "100.1", null, "Is the release out?");
        seedMessage(ws, "C1", "100.2", "100.1", "Words of the author who refuses");
        fixtureRows.update(
                "UPDATE slack.message SET author_slack_user_id = 'U2' WHERE workspace_id = ? AND slack_ts = '100.2'",
                ws);
        seedMessage(ws, "C1", "100.3", "100.1", "Tomorrow morning.");
        var arriving = mock(SlackMessageRepository.class, delegatesTo(messageRepository));
        doAnswer(call -> {
                    var read = messageRepositoryRows.findThreadMessages(
                            call.getArgument(0),
                            call.getArgument(1),
                            call.getArgument(2),
                            call.getArgument(3),
                            call.getArgument(4));
                    seedMessage(ws, "C1", "100.4", "100.1", "Thank you.");
                    return read;
                })
                .when(arriving)
                .findThreadMessages(anyLong(), anyString(), anyString(), anyString(), any());

        assertThat(texts(projectorReading(arriving).threadPayload(ws, "T" + ws, "C1", "100.1")))
                .as("the new message is not read yet, and nobody refused it")
                .containsExactly("Is the release out?", LeftOutWords.MARKER, "Tomorrow morning.");
        assertThat(texts(projector.threadPayload(ws, "T" + ws, "C1", "100.1")))
                .containsExactly("Is the release out?", LeftOutWords.MARKER, "Tomorrow morning.", "Thank you.");
    }

    @Test
    void shouldLeaveOutTheWordsOfAnAuthorWhoRefusesAfterTheThreadWasFoundReadable() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        long refusing = slackMember(ws, "U2");
        seedMessage(ws, "C1", "100.1", null, "Is the release out?");
        seedMessage(ws, "C1", "100.2", "100.1", "Words of the author who refuses");
        fixtureRows.update(
                "UPDATE slack.message SET author_slack_user_id = 'U2' WHERE workspace_id = ? AND slack_ts = '100.2'",
                ws);
        var refusal = mock(SlackMessageRepository.class, delegatesTo(messageRepository));
        doAnswer(call -> {
                    long readable = messageRepositoryRows.countReadableTurns(
                            call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3));
                    fixtureRows.update(
                            "UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", refusing);
                    return readable;
                })
                .when(refusal)
                .countReadableTurns(anyLong(), anyString(), anyString(), anyString());

        assertThat(texts(projectorReading(refusal).threadPayload(ws, "T" + ws, "C1", "100.1")))
                .containsExactly("Is the release out?", LeftOutWords.MARKER);
    }

    @ParameterizedTest(name = "link removed: {0}")
    @ValueSource(booleans = {false, true})
    void shouldWithholdFromAiOnlyTheWordsOfTheAuthorWhoRefusesInThisTeam(boolean linkRemoved) {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        long refusing = slackMember(ws, "U2");
        long elsewhere = slackMember(newWorkspace(), "U3");
        fixtureRows.update(
                "UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id IN (?, ?)", refusing, elsewhere);
        if (linkRemoved) fixtureRows.update("UPDATE identity SET disabled_at = now() WHERE account_id = ?", refusing);
        seedMessage(ws, "C1", "100.1", null, "An author without an account");
        seedTurnOf(ws, "U2", null, "100.2", "Words of the author who refuses");
        seedTurnOf(ws, "U3", null, "100.3", "The same Slack user ID refuses in another team");

        var streamed = new ArrayList<String>();
        projector.forEachWorkspaceMessage(
                ws, message -> streamed.add(message.path("text").asString()));

        assertThat(streamed)
                .containsExactly("An author without an account", "The same Slack user ID refuses in another team");
        assertThat(projector.isMessageReadable(ws, "C1", "100.1")).isTrue();
        assertThat(projector.isMessageReadable(ws, "C1", "100.2")).isFalse();
        assertThat(projector.isMessageReadable(ws, "C1", "100.3")).isTrue();
        assertThat(messageRepositoryRows.countReadableTurns(ws, "T" + ws, "C1", "100.1"))
                .isEqualTo(2);
        assertThat(messageRepositoryRows.countVisibleTurns(ws, "T" + ws, "C1", "100.1"))
                .isEqualTo(3);
        assertThat(texts(projector.threadPayload(ws, "T" + ws, "C1", "100.1")))
                .containsExactly(
                        "An author without an account",
                        LeftOutWords.MARKER,
                        "The same Slack user ID refuses in another team");
    }

    /** Sign-in never stores such a person, so the test moves the identity by SQL. */
    @ParameterizedTest(name = "{0} at {1}")
    @CsvSource({"SLACK,https://slack.example", "OIDC,https://slack.com"})
    void shouldKeepTheWordsOfAnAuthorWhoseIdRefusesAtAnotherProvider(String type, String serverUrl) {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        long refusing = slackMember(ws, "U2");
        fixtureRows.update("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", refusing);
        seedMessage(ws, "C1", "100.1", null, "Is the release out?");
        seedTurnOf(ws, "U2", null, "100.2", "Tomorrow morning.");
        assertThat(projector.isMessageReadable(ws, "C1", "100.2")).isFalse();

        Long otherProvider = fixtureRows.queryForObject(
                "INSERT INTO integration_server (type, server_url) VALUES (?, ?) ON CONFLICT ON CONSTRAINT uq_integration_server"
                        + " DO UPDATE SET server_url = EXCLUDED.server_url RETURNING id",
                Long.class,
                type,
                serverUrl);
        fixtureRows.update("UPDATE identity SET server_id = ? WHERE account_id = ?", otherProvider, refusing);

        assertThat(projector.isMessageReadable(ws, "C1", "100.2")).isTrue();
        assertThat(texts(projector.threadPayload(ws, "T" + ws, "C1", "100.1")))
                .containsExactly("Is the release out?", "Tomorrow morning.");
    }

    /** The version of a thread is a digest of these bytes: another order or an empty name would review it again. */
    @Test
    void shouldWriteTheTurnsOfAThreadInTheirStoredForm() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        long member = slackMember(ws, "U2");
        fixtureRows.update("UPDATE account SET display_name = 'Grace' WHERE id = ?", member);
        fixtureRows.update(
                "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')", ws, member);
        seedMessage(ws, "C1", "100.1", null, "Is the release out?");
        seedTurnOf(ws, "U2", member, "100.2", "Tomorrow");
        messageRepositoryRows.applyEdit(ws, "T" + ws, "C1", "100.2", "Tomorrow morning.", Instant.now());

        assertThat(projector
                        .threadPayload(ws, "T" + ws, "C1", "100.1")
                        .path("messages")
                        .toString())
                .isEqualTo("""
                    [{"ts":"100.1","author":"U1","accountId":null,"text":"Is the release out?"},\
                    {"ts":"100.2","author":"U2","accountId":"%d","authorName":"Grace",\
                    "text":"Tomorrow morning.","edited":true}]\
                    """.formatted(member));
    }

    /** A reply in the thread {@code 100.1} of the channel {@code C1}. */
    private void seedTurnOf(long ws, String author, @Nullable Long accountId, String ts, String text) {
        seedMessage(ws, "C1", ts, "100.1", text);
        fixtureRows.update(
                "UPDATE slack.message SET author_slack_user_id = ?, author_account_id = ? WHERE workspace_id = ? AND"
                        + " slack_ts = ?",
                author,
                accountId,
                ws,
                ts);
    }

    private SlackThreadProjector projectorReading(SlackMessageRepository messages) {
        return new SlackThreadProjector(
                threads,
                messages,
                objectMapper,
                personCopies,
                slackConnections,
                accountIdentities,
                accounts,
                providers,
                participantConsent);
    }

    private static List<String> texts(ObjectNode payload) {
        return payload.path("messages")
                .valueStream()
                .map(message -> message.path("text").asString())
                .toList();
    }

    @Test
    void shouldReadAThreadThatStartedBeforeAHistoryGapAsTruncated() {
        long ws = newWorkspace();
        seedChannel(ws, "C1", "ACTIVE");
        seedMessage(ws, "C1", "100.0", null, "a thread a backfill may have read in part");
        seedMessage(ws, "C1", "200.0", null, "a thread read whole");

        channelsRows.recordHistoryGap(ws, "C1", "150.0");
        // A later, smaller gap never narrows the recorded one.
        channelsRows.recordHistoryGap(ws, "C1", "120.0");

        assertThat(projector
                        .threadPayload(ws, "T" + ws, "C1", "100.0")
                        .path("truncated")
                        .asBoolean())
                .isTrue();
        assertThat(projector
                        .threadPayload(ws, "T" + ws, "C1", "200.0")
                        .path("truncated")
                        .asBoolean())
                .isFalse();

        // A completed first window that left nothing unread closes the gap.
        fixtureRows.update("UPDATE slack.channel SET last_history_synced_ts = '300.0' WHERE workspace_id = ?", ws);
        channelsRows.closeFirstHistoryWindow(ws, "C1", "300.0", null);

        assertThat(projector
                        .threadPayload(ws, "T" + ws, "C1", "100.0")
                        .path("truncated")
                        .asBoolean())
                .isFalse();
    }

    private ObjectNode payload(long workspace, long reader) {
        return projector.buildPayload(workspace, reader, Set.copyOf(projector.participated(workspace, reader)));
    }
}
