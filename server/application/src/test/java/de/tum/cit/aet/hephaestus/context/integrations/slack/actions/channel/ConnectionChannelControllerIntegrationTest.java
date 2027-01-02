package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.ConnectionChannelConsentTarget;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.ConnectionChannelController;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.ConnectionChannelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelConsentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.UpdateConnectionChannelRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences.SlackOptOutDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.SlackConversationInfo;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.StoredCheckFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * End-to-end tests for {@link ConnectionChannelController} — the per-workspace channel activation control plane. The
 * whole Slack surface is enabled ({@code hephaestus.integration.slack.enabled=true}) so the guarded controller +
 * service + audit repository run against a real Postgres via {@link WebTestClient}. {@link SlackMessageService} is
 * mocked so no test contacts a live Slack workspace. The lifecycle test drives outbox confirmation.
 *
 * <p>Each test asserts a real behavior that would fail if the guard or side effect were removed: activation queues one
 * announcement and writes an audit row without enabling ingestion; a non-admin is 403; an illegal edge is 409;
 * revoke erases raw + derived data; the audit trail lists chronologically; and another workspace's channel is 404.
 */
class ConnectionChannelControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private WebTestClient webTestClient;

    private SlackMonitoredChannelRepository monitoredChannelRepository;

    private SlackChannelConsentEventRepository consentEventRepository;

    private SlackMessageRepository messageRepository;

    private SlackThreadRepository threadRepository;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackChannelConsentEventRepository consentEventRepository,
            SlackMessageRepository messageRepository,
            SlackThreadRepository threadRepository) {
        this.monitoredChannelRepository = fixtures.asWorkspaceCaller(monitoredChannelRepository);
        this.consentEventRepository = fixtures.asWorkspaceCaller(consentEventRepository);
        this.messageRepository = fixtures.asWorkspaceCaller(messageRepository);
        this.threadRepository = fixtures.asWorkspaceCaller(threadRepository);
    }

    @Autowired
    private FeedbackResponseRepository responses;

    @Autowired
    private SlackMessageService slackMessageService;

    @Autowired
    private ConnectionRepository connections;

    private long connectionId;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private Workspace workspace;
    private ProviderUser owner;

    @AfterEach
    void resetSlackMessageService() {
        reset(slackMessageService);
    }

    @BeforeEach
    void setUp() {
        clearInvocations(slackMessageService);
        owner = persistUser("slack-chan-owner-" + System.nanoTime());
        workspace = createWorkspace(
                "slack-chan-" + System.nanoTime(), "Slack Channel Test", "slack-chan-org", AccountType.ORG, owner);
        connect("T1");
    }

    private void connect(String teamId) {
        var connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(teamId, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionId = connections.saveAndFlush(connection).getId();
    }

    @Test
    @WithAdminUser
    @DisplayName("admin requests activation: durable announcement queued, ingestion remains off")
    void activatePendingChannel_asAdmin() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.PENDING, null);

        patchConsent("C1", ConsentState.ACTIVE, "pilot go")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.consent")
                .isEqualTo("activating")
                .jsonPath("$.state")
                .isEqualTo("waiting")
                .jsonPath("$.can")
                .isEqualTo(List.of("end"));

        assertThat(channel("C1").getConsentAnnouncedAt()).isNull();
        assertThat(currentState("C1")).isEqualTo(ConsentState.ACTIVATING);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id=? AND kind='SLACK_CONSENT'",
                        Long.class,
                        workspace.getId()))
                .isEqualTo(1L);
        verify(slackMessageService, never()).postAdmitted(anyLong(), any(), any());

        // Audit row: the admin requested activation; the action must confirm it separately.
        var events = consentEventRepository.findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(
                workspace.getId(), "C1");
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getFromState()).isEqualTo(ConsentState.PENDING);
        assertThat(events.get(0).getToState()).isEqualTo(ConsentState.ACTIVATING);
        assertThat(events.get(0).getActorAccountId()).isEqualTo(adminUserId());
        assertThat(events.get(0).getReason()).isEqualTo("pilot go");
    }

    @Test
    @WithAdminUser
    void shouldAskOnceToPostTheReadersNoticeInTheNamedActiveChannels() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.ACTIVE, Instant.now());
        seedChannel(workspace.getId(), "C2", ConsentState.ACTIVE, Instant.now());
        seedChannel(workspace.getId(), "C3", ConsentState.PAUSED, Instant.now());

        for (int i = 0; i < 2; i++)
            postReadersNotice(List.of("C1", "C3"))
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.channels[*].nativeId")
                    .isEqualTo(List.of("C1", "C3"))
                    .jsonPath("$.channels[*].readersNotice")
                    .isEqualTo(List.of("posting", "not_posted"));
        postReadersNotice(List.of("C2", "C-UNKNOWN")).expectStatus().isNotFound();
        seedChannel(workspace.getId(), "C4", ConsentState.ACTIVE, Instant.now());
        fixtureRows.update("UPDATE slack.channel SET connection_id=NULL WHERE slack_channel_id='C4'");
        postReadersNotice(List.of("C2", "C4")).expectStatus().isNotFound();
        postReadersNotice(List.of()).expectStatus().isBadRequest();

        assertThat(fixtureRows.queryForList(
                        "SELECT payload->>'channelId' FROM agent_action WHERE workspace_id=? AND kind='SLACK_CONSENT'",
                        String.class,
                        workspace.getId()))
                .containsExactly("C1");
        assertThat(currentState("C1")).isEqualTo(ConsentState.ACTIVE);
    }

    @Test
    @WithMentorUser
    void shouldNotLetAMemberPostTheReadersNotice() {
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.MEMBER);

        postReadersNotice(List.of("C1")).expectStatus().isForbidden();
    }

    @Test
    @WithAdminUser
    void shouldOfferTheReadersNoticeAgainAfterItsPostFailed() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.ACTIVE, Instant.now());
        var stored = channel("C1");
        stored.setReadersNoticeFailed(true);
        monitoredChannelRepository.save(stored);

        channels(HttpMethod.GET, "/C1")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.channel.readersNotice")
                .isEqualTo("failed")
                .jsonPath("$.channel.can")
                .isEqualTo(List.of("pause", "post_readers_notice", "end"));
        postReadersNotice(List.of("C1"))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.channels[0].readersNotice")
                .isEqualTo("posting")
                .jsonPath("$.channels[0].can")
                .isEqualTo(List.of("pause", "end"));
    }

    /** The notice names who can read a channel, so the admin sees its words before it goes out. */
    @Test
    @WithAdminUser
    void shouldShowTheExactWordsOfTheReadersNotice() {
        ensureAdminMembership(workspace);

        channels(HttpMethod.GET, "/readers-notice")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.paragraphs")
                .isEqualTo(SlackConsentBlocks.readersNoticeText());
    }

    @Test
    @WithAdminUser
    void shouldSayWhyAChannelIsPausedAndThatItIsArchived() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.PAUSED, Instant.now());
        var stored = channel("C1");
        stored.setPauseReason(SlackMonitoredChannel.PauseReason.ARCHIVED);
        stored.setArchivedAt(Instant.now());
        monitoredChannelRepository.save(stored);

        channels(HttpMethod.GET, "/C1")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.channel.pauseReason")
                .isEqualTo("archived")
                .jsonPath("$.channel.archived")
                .isEqualTo(true);
    }

    private WebTestClient.ResponseSpec postReadersNotice(List<String> channels) {
        return channels(HttpMethod.POST, "/readers-notice")
                .bodyValue(new PostReadersNoticeRequestDTO(channels))
                .exchange();
    }

    @Test
    @WithAdminUser
    void shouldNameThePeopleOfTheWorkspaceWhoOptedOut() {
        ensureAdminMembership(workspace);
        long slack = WorkFixtures.slackServer(workspace.getId());
        link(slack, "T1", "U-LINKED", "Ada");
        link(slack, "T1", "U-DISCONNECTED", "Grace");
        disconnect(slack, "U-DISCONNECTED");
        link(slack, "T1", "U-MOVED", "Joan");
        long current = identityOf(slack, "U-MOVED");
        link(slack, "T1", "U-MOVED-LATER", "Mary");
        disconnect(slack, "U-MOVED-LATER");
        fixtureRows.update(
                "UPDATE identity SET provider_user_key='U-MOVED' WHERE id=?", identityOf(slack, "U-MOVED-LATER"));
        assertThat(identityOf(slack, "U-MOVED")).isGreaterThan(current);
        eraseIn(slack, "T1", "U-ERASED");
        optOut(workspace, "U-MOVED", true, 5);
        optOut(workspace, "U-DISCONNECTED", true, 4);
        optOut(workspace, "U-LINKED", true, 3);
        optOut(workspace, "U-ERASED", true, 2);
        optOut(workspace, "U-UNLINKED", true, 1);
        optOut(workspace, "U-IN", false, 0);
        optOut(otherWorkspace(), "U-OTHER", true, 0);

        assertThat(readOptOuts())
                .containsExactly(
                        new SlackOptOutDTO("U-MOVED", "Joan", OPTED_OUT.plusSeconds(5)),
                        new SlackOptOutDTO("U-DISCONNECTED", "Grace", OPTED_OUT.plusSeconds(4)),
                        new SlackOptOutDTO("U-LINKED", "Ada", OPTED_OUT.plusSeconds(3)),
                        new SlackOptOutDTO("U-UNLINKED", null, OPTED_OUT.plusSeconds(1)));
    }

    /** In another team the same Slack user ID can be another person. */
    @Test
    @WithAdminUser
    void shouldNameNobodyFromAnotherTeamAfterAReconnect() {
        ensureAdminMembership(workspace);
        long slack = WorkFixtures.slackServer(workspace.getId());
        link(slack, "T1", "U-FIRST", "Ada");
        link(slack, "T2", "U-SECOND", "Grace");
        eraseIn(slack, "T1", "U-ERASED-BEFORE");
        eraseIn(slack, "T2", "U-ERASED-NOW");
        for (var user : List.of("U-FIRST", "U-SECOND", "U-ERASED-BEFORE", "U-ERASED-NOW"))
            optOut(workspace, user, true, 0);
        var first = connections
                .findByProviderAccount(workspace.getId(), IntegrationKind.SLACK, "T1")
                .orElseThrow();
        ConnectionFixtures.reachState(first, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(first);
        long ended = connectionId;
        connect("T2");

        assertThat(readOptOuts()).isEmpty();
        connectionId = ended;
        assertThat(readOptOuts()).isEmpty();
    }

    private static final Instant OPTED_OUT = Instant.parse("2020-01-01T00:00:00Z");

    private Workspace otherWorkspace() {
        return createWorkspace(
                "slack-other-" + System.nanoTime(),
                "Other",
                "other-org",
                AccountType.ORG,
                persistUser("other-owner-" + System.nanoTime()));
    }

    private void optOut(Workspace chosenIn, String slackUserId, boolean optedOut, long later) {
        fixtureRows.update(
                "INSERT INTO slack.participant_consent (workspace_id, slack_team_id, slack_user_id,"
                        + " ingestion_opted_out, decided_at) VALUES (?,'T1',?,?,?)",
                chosenIn.getId(),
                slackUserId,
                optedOut,
                Timestamp.from(OPTED_OUT.plusSeconds(later)));
    }

    private void link(long slack, String teamId, String slackUserId, String name) {
        long account = Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO account(display_name) VALUES (?) RETURNING id", Long.class, name));
        fixtureRows.update(
                "INSERT INTO identity(account_id,server_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,?,now(),'MANUAL')",
                account,
                slack,
                slackUserId,
                teamId);
    }

    private void disconnect(long slack, String slackUserId) {
        fixtureRows.update(
                "UPDATE identity SET disabled_at=now() WHERE server_id=? AND provider_user_key=?", slack, slackUserId);
    }

    /** The newest link of this Slack user. */
    private long identityOf(long slack, String slackUserId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT max(id) FROM identity WHERE server_id=? AND provider_user_key=? AND provider_team_id='T1'",
                Long.class,
                slack,
                slackUserId));
    }

    private void eraseIn(long slack, String teamId, String slackUserId) {
        fixtureRows.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,?,'ERASED')",
                UUID.randomUUID(),
                slack,
                slackUserId,
                teamId);
    }

    private List<SlackOptOutDTO> readOptOuts() {
        return Objects.requireNonNull(optOuts()
                .expectStatus()
                .isOk()
                .expectBodyList(SlackOptOutDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    @WithMentorUser
    void shouldNotTellAMemberWhoOptedOut() {
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.MEMBER);

        optOuts().expectStatus().isForbidden();
    }

    private WebTestClient.ResponseSpec optOuts() {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/opt-outs", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    @Test
    @WithAdminUser
    void shouldListTheChannelsOfTheConnectionWithoutNumbersAndWithoutTheStoredError() {
        ensureAdminMembership(workspace);
        Instant announced = Instant.parse("2020-01-01T00:00:00Z");
        seedChannel(workspace.getId(), "C1", ConsentState.ACTIVE, announced);
        seedChannel(workspace.getId(), "C2", ConsentState.PENDING, null);
        seedChannel(workspace.getId(), "C3", ConsentState.REVOKED, null);
        seedChannel(otherWorkspace().getId(), "C-OTHER", ConsentState.PENDING, null);
        messageRepository.insertIfAbsent(workspace.getId(), "T1", "C1", "100.1", null, "U1", null, "hello");
        var stored = channel("C1");
        stored.setChannelName("a-team");
        stored.setLastSyncError("Slack said: private words");
        monitoredChannelRepository.save(stored);

        var body = channels(HttpMethod.GET, "")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.channels[*].nativeId")
                .isEqualTo(List.of("C1", "C2"))
                .jsonPath("$.channels[0].name")
                .isEqualTo("a-team")
                .jsonPath("$.channels[0].reference.availability")
                .isEqualTo("AVAILABLE")
                .jsonPath("$.channels[0].reference.id")
                .isEqualTo("C1")
                .jsonPath("$.channels[0].consentAnnouncedAt")
                .isEqualTo("2020-01-01T00:00:00Z")
                .jsonPath("$.channels[1].consentAnnouncedAt")
                .doesNotExist()
                .jsonPath("$.channels[0].state")
                .isEqualTo("failed")
                .jsonPath("$.channels[0].can")
                .isEqualTo(List.of("pause", "post_readers_notice", "end"))
                .jsonPath("$.channels[1].state")
                .isEqualTo("waiting")
                .jsonPath("$.channels[1].can")
                .isEqualTo(List.of("activate", "end"))
                .returnResult()
                .getResponseBodyContent();
        assertThat(new String(Objects.requireNonNull(body), StandardCharsets.UTF_8))
                .doesNotContain("private words")
                .doesNotContain("count");
    }

    @Test
    @WithAdminUser
    void shouldNotFindTheConnectionOfAnotherWorkspaceOrAnotherTool() {
        ensureAdminMembership(workspace);
        connectActivitySource(workspace, ensureGitHubProvider());
        long slack = connectionId;
        connectionId = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow()
                .getId();
        channels(HttpMethod.GET, "").exchange().expectStatus().isNotFound().expectBody(Void.class);
        optOuts().expectStatus().isNotFound().expectBody(Void.class);

        connectionId = slack;
        var other = otherWorkspace();
        ensureAdminMembership(other);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/channels", other.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldNotTouchTheChannelsOfAnEndedConnection() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.PAUSED, null);
        long ended = connectionId;
        var first = connections.findById(ended).orElseThrow();
        ConnectionFixtures.reachState(first, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(first);
        patchConsent("C1", ConsentState.ACTIVE, null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        end("C1", version("C1")).expectStatus().isEqualTo(409).expectBody(Void.class);

        connect("T2");
        channels(HttpMethod.GET, "")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.channels")
                .isEmpty();
        end("C1", version("C1")).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(currentState("C1")).isEqualTo(ConsentState.PAUSED);
    }

    @Test
    @WithAdminUser
    void shouldOfferOnlyTheChannelsThatAreNotIncluded() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.PAUSED, null);
        seedChannel(workspace.getId(), "C4", ConsentState.REVOKED, null);
        when(slackMessageService.listConversations(workspace.getId()))
                .thenReturn(List.of(
                        new SlackConversationInfo("G2", "Zeta-two", true, true, false),
                        new SlackConversationInfo("C3", "archive-three", false, false, true),
                        new SlackConversationInfo("C4", "ended-four", false, true, false),
                        new SlackConversationInfo("C1", "team-one", false, true, false)));

        channels(HttpMethod.GET, "/available")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .cacheControl(CacheControl.noStore())
                .expectBody()
                .jsonPath("$.channels[*].nativeId")
                .isEqualTo(List.of("C4", "G2"))
                .jsonPath("$.channels[1].privateChannel")
                .isEqualTo(true);
        channels(HttpMethod.GET, "/available?q=zeta")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.channels[*].nativeId")
                .isEqualTo(List.of("G2"));

        when(slackMessageService.listConversations(workspace.getId()))
                .thenThrow(new SlackSendException(workspace.getId(), "", "transport_failure"));
        channels(HttpMethod.GET, "/available")
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .expectBody(Void.class);
        channels(HttpMethod.GET, "")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.channels.length()")
                .isEqualTo(1);
    }

    @Test
    @WithAdminUser
    void shouldPutAChannelOnTheListOnceUnderItsNameInSlack() {
        ensureAdminMembership(workspace);
        String channelId = "C0123456789";
        when(slackMessageService.lookupConversation(workspace.getId(), channelId))
                .thenReturn(Optional.of(new SlackConversationInfo(channelId, "team-one", false, true, false)));

        register(channelId);

        SlackMonitoredChannel stored = channel(channelId);
        assertThat(stored.getChannelName()).isEqualTo("team-one");
        assertThat(stored.getConsentState()).isEqualTo(ConsentState.PENDING);
        register(channelId);
        assertThat(channel(channelId).getId()).isEqualTo(stored.getId());
        assertThat(consentEventRepository.findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(
                        workspace.getId(), channelId))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getFromState()).isNull();
                    assertThat(event.getToState()).isEqualTo(ConsentState.PENDING);
                    assertThat(event.getActorAccountId()).isEqualTo(adminUserId());
                });
    }

    @Test
    @WithMentorUser
    @DisplayName("non-admin cannot activate a channel → 403, state unchanged")
    void activate_asNonAdmin_forbidden() {
        ProviderUser member = persistUser("mentor");
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        seedChannel(workspace.getId(), "C1", ConsentState.PENDING, null);

        patchConsent("C1", ConsentState.ACTIVE, null)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(monitoredChannelRepository
                        .findByWorkspaceIdAndSlackChannelId(workspace.getId(), "C1")
                        .orElseThrow()
                        .getConsentState())
                .isEqualTo(ConsentState.PENDING);
        verify(slackMessageService, never()).postAdmitted(anyLong(), any(), any());
    }

    @Test
    @WithAdminUser
    @DisplayName("illegal transition PENDING → PAUSED → 409, no audit row")
    void illegalTransition_conflict() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.PENDING, null);

        patchConsent("C1", ConsentState.PAUSED, null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(consentEventRepository.findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(
                        workspace.getId(), "C1"))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    @DisplayName("the end erases the channel's raw messages, thread aggregate, and derived feedback")
    void revokeErasesRawAndDerived() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.ACTIVE, Instant.parse("2020-01-01T00:00:00Z"));

        // Raw content: one message + one thread aggregate.
        messageRepository.insertIfAbsent(workspace.getId(), "T1", "C1", "100.1", null, "U1", null, "hello");
        long threadId = seedThread(workspace.getId(), "C1", "100.1");
        // Derived slack.thread check + feedback anchored to the thread id.
        var checks = new StoredCheckFixtures(context, fixtureRows, workspace, "chan-practice");
        SlackThreadTestSupport.ThreadCheck conv = checks.onThread(threadId, accountId(owner));
        UUID practiceCheckId = conv.checkId();
        UUID responseId = conv.responseId();

        end("C1", "0.old").expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(currentState("C1")).isEqualTo(ConsentState.ACTIVE);
        var version = version("C1");
        end("C1", version).expectStatus().isNoContent().expectBody(Void.class);
        end("C1", version).expectStatus().isNoContent().expectBody(Void.class);
        end("C-NEVER", version).expectStatus().isNotFound().expectBody(Void.class);

        // Channel flipped to REVOKED (row survives as the terminal record) …
        assertThat(currentState("C1")).isEqualTo(ConsentState.REVOKED);
        // … raw content gone …
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspace.getId(), "C1", "100.1"))
                .isFalse();
        assertThat(threadRepository.findById(threadId)).isEmpty();
        // … derived feedback + check gone.
        assertThat(responses.findById(responseId)).isEmpty();
        assertThat(checks.has(practiceCheckId)).isFalse();

        // … but the immutable accountability record of the erasure itself survives: the ACTIVE → REVOKED audit row is
        // NOT swept with the content (a future broad-purge that added slack.channel_consent_event to the erase set
        // would make this vanish).
        var events = consentEventRepository.findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(
                workspace.getId(), "C1");
        assertThat(events).extracting(e -> e.getToState()).containsExactly(ConsentState.REVOKED);
    }

    @Test
    @WithAdminUser
    @DisplayName("consent-events lists the channel's transition history chronologically")
    void auditListReturnsHistory() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.ACTIVE, Instant.parse("2020-01-01T00:00:00Z"));

        patchConsent("C1", ConsentState.PAUSED, "pause for review")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        patchConsent("C1", ConsentState.ACTIVE, "resume").expectStatus().isOk().expectBody(Void.class);

        List<SlackChannelConsentEventDTO> events = webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/connections/{id}/channels/{c}/consent-events",
                        workspace.getWorkspaceSlug(),
                        connectionId,
                        "C1")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(SlackChannelConsentEventDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(events).hasSize(2);
        assertThat(events)
                .extracting(SlackChannelConsentEventDTO::toState)
                .containsExactly(ConsentState.PAUSED, ConsentState.ACTIVE);
        assertThat(events.get(0).actorAccountId()).isEqualTo(Long.toString(adminUserId()));
    }

    @Test
    @WithAdminUser
    @DisplayName("another workspace's channel is not visible → 404 (isolation)")
    void workspaceIsolation() {
        ensureAdminMembership(workspace);
        Workspace other = createWorkspace(
                "slack-other-" + System.nanoTime(),
                "Other",
                "other-org",
                AccountType.ORG,
                persistUser("other-owner-" + System.nanoTime()));
        seedChannel(other.getId(), "C-OTHER", ConsentState.PENDING, null);

        // Reaching the other workspace's channel through THIS workspace's URL resolves to nothing → 404.
        patchConsent("C-OTHER", ConsentState.ACTIVE, null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/connections/{id}/channels/{c}/consent-events",
                        workspace.getWorkspaceSlug(),
                        connectionId,
                        "C-OTHER")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        // The other workspace's channel is untouched.
        assertThat(monitoredChannelRepository
                        .findByWorkspaceIdAndSlackChannelId(other.getId(), "C-OTHER")
                        .orElseThrow()
                        .getConsentState())
                .isEqualTo(ConsentState.PENDING);
    }

    @Test
    @WithAdminUser
    void clientsCannotSetDeliveryOwnedConsentStates() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.PENDING, null);
        for (var consent : List.of("activating", "revoked"))
            channels(HttpMethod.PATCH, "/C1")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("consent", consent))
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        assertThat(currentState("C1")).isEqualTo(ConsentState.PENDING);
    }

    // --- helpers ---

    private WebTestClient.RequestBodySpec channels(HttpMethod method, String rest) {
        return webTestClient
                .method(method)
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/connections/" + connectionId + "/channels"
                        + rest)
                .headers(TestAuthUtils.withCurrentUser());
    }

    private WebTestClient.ResponseSpec patchConsent(String channelId, ConsentState target, @Nullable String reason) {
        return channels(HttpMethod.PATCH, "/" + channelId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateConnectionChannelRequestDTO(
                        ConnectionChannelConsentTarget.valueOf(target.name()), reason))
                .exchange();
    }

    private WebTestClient.ResponseSpec end(String channelId, String version) {
        return channels(HttpMethod.DELETE, "/" + channelId + "?version=" + version)
                .exchange();
    }

    private String version(String channelId) {
        return ConnectionChannelDTO.version(channel(channelId));
    }

    private WebTestClient.BodyContentSpec include(String channelId) {
        return channels(HttpMethod.POST, "")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("channels", List.of(Map.of("nativeId", channelId))))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }

    private void register(String channelId) {
        include(channelId)
                .jsonPath("$.results[0].channel.nativeId")
                .isEqualTo(channelId)
                .jsonPath("$.results[0].channel.consent")
                .isEqualTo("pending");
    }

    private SlackMonitoredChannel channel(String channelId) {
        return monitoredChannelRepository
                .findByWorkspaceIdAndSlackChannelId(workspace.getId(), channelId)
                .orElseThrow();
    }

    private ConsentState currentState(String channelId) {
        return channel(channelId).getConsentState();
    }

    private Long adminUserId() {
        return workspaceMembershipService.accountIdForUser(
                userRepository.findByLogin("admin").orElseThrow().getId());
    }

    private void seedChannel(long workspaceId, String channelId, ConsentState state, @Nullable Instant announcedAt) {
        SlackMonitoredChannel channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setServerId(WorkFixtures.slackServer(workspaceId));
        channel.setSlackTeamId("T1");
        if (workspaceId == workspace.getId()) channel.setConnectionId(connectionId);
        channel.setSlackChannelId(channelId);
        channel.setConsentState(state);
        channel.setConsentAnnouncedAt(announcedAt);
        channel.setIngestAfter(announcedAt);
        monitoredChannelRepository.save(channel);
    }

    private long seedThread(long workspaceId, String channelId, String threadTs) {
        monitoredChannelRepository.flush();
        OrganizationJobs.workspace(workspaceId)
                .run(() -> threadRepository.upsertOnMessage(workspaceId, "T1", channelId, threadTs, threadTs, null));
        return threadRepository
                .findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
                        workspaceId, "T1", channelId, threadTs)
                .orElseThrow()
                .getId();
    }
}
