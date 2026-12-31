package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService.SlackConversationInfo;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.preferences.SlackOptOutDTO;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * End-to-end tests for {@link SlackChannelAdminController} — the per-workspace channel activation control plane. The
 * whole Slack surface is enabled ({@code hephaestus.integration.slack.enabled=true}) so the guarded controller +
 * service + audit repository run against a real Postgres via {@link WebTestClient}. {@link SlackMessageService} is
 * mocked so no test contacts a live Slack workspace. The lifecycle test drives outbox confirmation.
 *
 * <p>Each test asserts a real behavior that would fail if the guard or side effect were removed: activation queues one
 * announcement and writes an audit row without enabling ingestion; a non-admin is 403; an illegal edge is 409;
 * revoke erases raw + derived data; the audit trail lists chronologically; and another workspace's channel is 404.
 */
class SlackChannelAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ReviewPracticeRepository assignments;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Autowired
    private SlackChannelConsentEventRepository consentEventRepository;

    @Autowired
    private SlackMessageRepository messageRepository;

    @Autowired
    private SlackThreadRepository threadRepository;

    @Autowired
    private ResultRepository practiceResultRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private FeedbackBasisRepository feedbackEvidenceRepository;

    @Autowired
    private SlackMessageService slackMessageService;

    @Autowired
    private ConnectionRepository connections;

    private long connectionId;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private User owner;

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
        var connection = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(teamId, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionId = connections.saveAndFlush(connection).getId();
    }

    @Test
    @WithAdminUser
    @DisplayName("admin requests activation: durable announcement queued, ingestion remains off")
    void activatePendingChannel_asAdmin() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.PENDING, null);

        SlackMonitoredChannelDTO result = patchConsent("C1", ConsentState.ACTIVE, "pilot go")
                .expectStatus()
                .isOk()
                .expectBody(SlackMonitoredChannelDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(result).isNotNull();
        assertThat(result.consentState()).isEqualTo(ConsentState.ACTIVATING);
        assertThat(result.consentAnnouncedAt()).isNull();
        assertThat(currentState("C1")).isEqualTo(ConsentState.ACTIVATING);
        assertThat(jdbc.queryForObject(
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
            assertThat(postReadersNotice(List.of("C1", "C3"))
                            .expectStatus()
                            .isOk()
                            .expectBodyList(SlackMonitoredChannelDTO.class)
                            .returnResult()
                            .getResponseBody())
                    .extracting(SlackMonitoredChannelDTO::readersNotice)
                    .containsExactly(
                            SlackMonitoredChannelDTO.ReadersNotice.POSTING,
                            SlackMonitoredChannelDTO.ReadersNotice.NOT_POSTED);
        postReadersNotice(List.of("C2", "C-UNKNOWN")).expectStatus().isNotFound();
        seedChannel(workspace.getId(), "C4", ConsentState.ACTIVE, Instant.now());
        jdbc.update("UPDATE slack_monitored_channel SET connection_id=NULL WHERE slack_channel_id='C4'");
        postReadersNotice(List.of("C2", "C4")).expectStatus().isNotFound();
        postReadersNotice(List.of()).expectStatus().isBadRequest();

        assertThat(jdbc.queryForList(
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

    private WebTestClient.ResponseSpec postReadersNotice(List<String> channels) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/slack/channels/readers-notice", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new PostSlackReadersNoticeRequestDTO(channels))
                .exchange();
    }

    @Test
    @WithAdminUser
    void shouldNameThePeopleOfTheWorkspaceWhoOptedOut() {
        ensureAdminMembership(workspace);
        long slack = slackProvider();
        link(slack, "T1", "U-LINKED", "Ada");
        eraseIn(slack, "T1", "U-ERASED");
        optOut(workspace, "U-LINKED", true, 3);
        optOut(workspace, "U-ERASED", true, 2);
        optOut(workspace, "U-UNLINKED", true, 1);
        optOut(workspace, "U-IN", false, 0);
        optOut(otherWorkspace(), "U-OTHER", true, 0);

        assertThat(readOptOuts())
                .containsExactly(
                        new SlackOptOutDTO("U-LINKED", "Ada", OPTED_OUT.plusSeconds(3)),
                        new SlackOptOutDTO("U-UNLINKED", null, OPTED_OUT.plusSeconds(1)));
    }

    /** In another team the same Slack user ID can be another person. */
    @Test
    @WithAdminUser
    void shouldNameNobodyFromAnotherTeamAfterAReconnect() {
        ensureAdminMembership(workspace);
        long slack = slackProvider();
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
        connect("T2");

        assertThat(readOptOuts()).isEmpty();
    }

    /** Slack can use one channel ID in two teams, so the count needs the workspace and the team. */
    @Test
    void shouldCountTheStoredMessagesOfAChannelInItsWorkspaceAndTeam() {
        long mine = workspace.getId();
        long other = otherWorkspace().getId();
        for (var ts : List.of("100.1", "100.2", "100.3"))
            messageRepository.insertIfAbsent(mine, "T1", "C1", ts, null, "U1", null, "hello");
        messageRepository.insertIfAbsent(mine, "T1", "C2", "100.1", null, "U1", null, "hello");
        messageRepository.insertIfAbsent(mine, "T2", "C1", "100.4", null, "U1", null, "hello");
        messageRepository.insertIfAbsent(other, "T1", "C1", "100.5", null, "U1", null, "hello");
        jdbc.update("UPDATE slack_message SET deleted_at=now() WHERE workspace_id=? AND slack_ts='100.3'", mine);

        assertThat(messageRepository.countByChannel(mine, "T1"))
                .extracting(count -> count.getChannelId() + " " + count.getMessages())
                .containsExactlyInAnyOrder("C1 2", "C2 1");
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
        jdbc.update(
                "INSERT INTO slack_participant_consent (workspace_id, slack_team_id, slack_user_id,"
                        + " ingestion_opted_out, decided_at) VALUES (?,'T1',?,?,?)",
                chosenIn.getId(),
                slackUserId,
                optedOut,
                Timestamp.from(OPTED_OUT.plusSeconds(later)));
    }

    private long slackProvider() {
        return Objects.requireNonNull(identityProviders
                .saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"))
                .getId());
    }

    private void link(long slack, String teamId, String slackUserId, String name) {
        long account = Objects.requireNonNull(
                jdbc.queryForObject("INSERT INTO account(display_name) VALUES (?) RETURNING id", Long.class, name));
        jdbc.update(
                "INSERT INTO identity(account_id,provider_id,provider_user_key,provider_team_id,linked_at,linked_via)"
                        + " VALUES (?,?,?,?,now(),'MANUAL')",
                account,
                slack,
                slackUserId,
                teamId);
    }

    private void eraseIn(long slack, String teamId, String slackUserId) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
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
                .uri("/workspaces/{slug}/slack/channels/opt-outs", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    @Test
    @WithAdminUser
    void shouldListOnlyTheChannelsOfTheWorkspaceWithTheirConsent() {
        ensureAdminMembership(workspace);
        Workspace other = createWorkspace(
                "slack-other-" + System.nanoTime(),
                "Other",
                "other-org",
                AccountType.ORG,
                persistUser("other-owner-" + System.nanoTime()));
        Instant announced = Instant.parse("2020-01-01T00:00:00Z");
        seedChannel(workspace.getId(), "C1", ConsentState.ACTIVE, announced);
        seedChannel(other.getId(), "C-OTHER", ConsentState.PENDING, null);
        SlackMonitoredChannel stored = channel("C1");
        stored.setChannelName("team-one");
        monitoredChannelRepository.save(stored);

        List<SlackMonitoredChannelDTO> channels = webTestClient
                .get()
                .uri("/workspaces/{slug}/slack/channels", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(SlackMonitoredChannelDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(channels)
                .containsExactly(new SlackMonitoredChannelDTO(
                        Long.toString(stored.getId()),
                        "T1",
                        "C1",
                        ConsentState.ACTIVE,
                        null,
                        false,
                        announced,
                        SlackMonitoredChannelDTO.ReadersNotice.NOT_POSTED,
                        null,
                        stored.getCreatedAt(),
                        ProviderReference.Origin.connection(connectionId, IntegrationKind.SLACK, null)
                                .channel("C1", "team-one")));
    }

    @Test
    @WithAdminUser
    void shouldOfferTheChannelsOfSlackByNameAndMarkTheOneOnTheList() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.PAUSED, null);
        when(slackMessageService.listConversations(workspace.getId()))
                .thenReturn(List.of(
                        new SlackConversationInfo("G2", "Zeta-two", true, false, false),
                        new SlackConversationInfo("C3", "archive-three", false, false, true),
                        new SlackConversationInfo("C1", "team-one", false, true, false)));

        List<SlackChannelCandidateDTO> candidates = webTestClient
                .get()
                .uri("/workspaces/{slug}/slack/channels/candidates", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(SlackChannelCandidateDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(candidates)
                .containsExactly(
                        new SlackChannelCandidateDTO("C3", "archive-three", false, false, true, null),
                        new SlackChannelCandidateDTO("C1", "team-one", false, true, false, ConsentState.PAUSED),
                        new SlackChannelCandidateDTO("G2", "Zeta-two", true, false, false, null));
    }

    @Test
    @WithAdminUser
    void shouldStartFreshOnlyAfterAnAdminErasesAnUnboundChannelWithMessagesFromTwoTeams() {
        ensureAdminMembership(workspace);
        long ws = workspace.getId();
        String id = "C0123456789";
        var legacy = new SlackThreadTestSupport(jdbc);
        legacy.seedChannel(ws, "T1", id, "ACTIVE");
        legacy.seedMessage(ws, "T1", id, "1700000000.000001", null, "Old root");
        legacy.seedMessage(ws, "T2", id, "1700000001.000001", null, "Unrelated message");
        legacy.seedThread(ws, id, "1700000000.000001", "1700000000.000001", 1, "{}");
        var old = channel(id);
        assertThat(old.getConnectionId()).isNull();
        postRegistration(id).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(currentState(id)).isEqualTo(ConsentState.ACTIVE);

        patchConsent(id, ConsentState.REVOKED, null).expectStatus().isOk().expectBody(Void.class);
        assertThat(currentState(id)).isEqualTo(ConsentState.REVOKED);
        assertThat(threadRepository.findIdsByWorkspaceIdAndSlackChannelId(ws, id))
                .isEmpty();
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(ws, id, "1700000000.000001"))
                .isFalse();
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(ws, id, "1700000001.000001"))
                .isFalse();

        var added = register(id, HttpStatus.OK);
        var fresh = channel(id);
        assertThat(fresh.getId()).isNotEqualTo(old.getId());
        assertThat(fresh.getSlackTeamId()).isEqualTo("T1");
        assertThat(fresh.getConnectionId()).isEqualTo(connectionId);
        assertThat(fresh.getConsentState()).isEqualTo(ConsentState.PENDING);
        assertThat(fresh.getConsentAnnouncementId()).isNull();
        assertThat(fresh.getIngestAfter()).isNull();
        assertThat(fresh.getChannelName()).isNull();
        assertThat(register(id, HttpStatus.OK)).isEqualTo(added);
        assertThat(consentEventRepository.findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(ws, id))
                .extracting(event -> event.getToState())
                .containsExactly(ConsentState.REVOKED, ConsentState.PENDING);
        patchConsent(id, ConsentState.ACTIVE, null).expectStatus().isOk().expectBody(Void.class);
        assertThat(currentState(id)).isEqualTo(ConsentState.ACTIVATING);
    }

    @Test
    @WithAdminUser
    void shouldRefuseToReplaceAnUnboundMonitorWithResidualDataOrAnotherTeam() {
        ensureAdminMembership(workspace);
        long ws = workspace.getId();
        var legacy = new SlackThreadTestSupport(jdbc);
        legacy.seedChannel(ws, "T2", "C00000001", "REVOKED");
        legacy.seedChannel(ws, "T1", "C00000002", "REVOKED");
        legacy.seedMessage(ws, "T2", "C00000002", "1700000000.000001", null, "Old message");
        legacy.seedChannel(ws, "T1", "C00000003", "REVOKED");
        legacy.seedThread(ws, "C00000003", "1700000000.000001", "1700000000.000001", 1, "{}");
        for (String id : List.of("C00000001", "C00000002", "C00000003")) {
            postRegistration(id).expectStatus().isNotFound().expectBody(Void.class);
            assertThat(channel(id).getConnectionId()).isNull();
        }
    }

    @Test
    @WithAdminUser
    void shouldPutAChannelOnTheListOnceUnderItsNameInSlack() {
        ensureAdminMembership(workspace);
        String channelId = "C0123456789";
        when(slackMessageService.lookupConversation(workspace.getId(), channelId))
                .thenReturn(Optional.of(new SlackConversationInfo(channelId, "team-one", false, true, false)));

        SlackMonitoredChannelDTO created = register(channelId, HttpStatus.CREATED);

        SlackMonitoredChannel stored = channel(channelId);
        assertThat(stored.getChannelName()).isEqualTo("team-one");
        assertThat(stored.getConsentState()).isEqualTo(ConsentState.PENDING);
        assertThat(created)
                .isEqualTo(new SlackMonitoredChannelDTO(
                        Long.toString(stored.getId()),
                        "T1",
                        channelId,
                        ConsentState.PENDING,
                        null,
                        false,
                        null,
                        SlackMonitoredChannelDTO.ReadersNotice.NOT_POSTED,
                        null,
                        stored.getCreatedAt(),
                        ProviderReference.Origin.connection(connectionId, IntegrationKind.SLACK, null)
                                .channel(channelId, "team-one")));
        assertThat(register(channelId, HttpStatus.OK)).isEqualTo(created);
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
        User mentor = persistUser("mentor");
        ensureMembership(workspace, mentor, WorkspaceRole.MEMBER);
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
    @DisplayName("PATCH to REVOKED erases the channel's raw messages, thread aggregate, and derived feedback")
    void revokeErasesRawAndDerived() {
        ensureAdminMembership(workspace);
        seedChannel(workspace.getId(), "C1", ConsentState.ACTIVE, Instant.parse("2020-01-01T00:00:00Z"));

        // Raw content: one message + one thread aggregate.
        messageRepository.insertIfAbsent(workspace.getId(), "T1", "C1", "100.1", null, "U1", null, "hello");
        long threadId = seedThread(workspace.getId(), "C1", "100.1");
        // Derived chat.thread result + feedback anchored to the thread id.
        SlackThreadTestSupport.BoundConversation conv = seedBoundConversation(threadId);
        UUID practiceResultId = conv.resultId();
        UUID feedbackId = conv.feedbackId();

        patchConsent("C1", ConsentState.REVOKED, null).expectStatus().isOk().expectBody(Void.class);

        // Channel flipped to REVOKED (row survives as the terminal record) …
        assertThat(currentState("C1")).isEqualTo(ConsentState.REVOKED);
        // … raw content gone …
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspace.getId(), "C1", "100.1"))
                .isFalse();
        assertThat(threadRepository.findById(threadId)).isEmpty();
        // … the item of the thread ended …
        assertThat(jdbc.queryForObject(
                        "SELECT removed_at IS NOT NULL FROM item WHERE workspace_id=? AND kind='chat.thread' AND source_id=?",
                        Boolean.class,
                        workspace.getId(),
                        threadId))
                .isTrue();
        // … derived feedback + result gone.
        assertThat(feedbackRepository.findById(feedbackId)).isEmpty();
        assertThat(practiceResultRepository.findById(practiceResultId)).isEmpty();

        // … but the immutable accountability record of the erasure itself survives: the ACTIVE → REVOKED audit row is
        // NOT swept with the content (a future broad-purge that added slack_channel_consent_event to the erase set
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
                .uri("/workspaces/{slug}/slack/channels/{c}/consent-events", workspace.getWorkspaceSlug(), "C1")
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
                .uri("/workspaces/{slug}/slack/channels/{c}/consent-events", workspace.getWorkspaceSlug(), "C-OTHER")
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
        webTestClient
                .patch()
                .uri("/workspaces/{slug}/slack/channels/C1", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("consentState", "ACTIVATING"))
                .exchange()
                .expectStatus()
                .isBadRequest();
        assertThat(currentState("C1")).isEqualTo(ConsentState.PENDING);
    }

    // --- helpers ---

    private WebTestClient.ResponseSpec patchConsent(String channelId, ConsentState target, @Nullable String reason) {
        return webTestClient
                .patch()
                .uri("/workspaces/{slug}/slack/channels/{c}", workspace.getWorkspaceSlug(), channelId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateSlackChannelConsentRequestDTO(
                        SlackChannelConsentTarget.valueOf(target.name()), reason))
                .exchange();
    }

    private WebTestClient.ResponseSpec postRegistration(String channelId) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/slack/channels", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("slackChannelId", channelId))
                .exchange();
    }

    private @Nullable SlackMonitoredChannelDTO register(String channelId, HttpStatus expected) {
        return postRegistration(channelId)
                .expectStatus()
                .isEqualTo(expected)
                .expectBody(SlackMonitoredChannelDTO.class)
                .returnResult()
                .getResponseBody();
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
        channel.setSlackTeamId("T1");
        if (workspaceId == workspace.getId()) channel.setConnectionId(connectionId);
        channel.setSlackChannelId(channelId);
        channel.setConsentState(state);
        channel.setConsentAnnouncedAt(announcedAt);
        channel.setIngestAfter(announcedAt);
        monitoredChannelRepository.save(channel);
    }

    private long seedThread(long workspaceId, String channelId, String threadTs) {
        SlackThread thread = new SlackThread();
        thread.setSlackTeamId("T1");
        if (workspaceId == workspace.getId()) thread.setConnectionId(connectionId);
        thread.setWorkspaceId(workspaceId);
        thread.setSlackChannelId(channelId);
        thread.setSlackThreadTs(threadTs);
        thread.setFirstTs(threadTs);
        thread.setLastTs(threadTs);
        thread.setMessageCount(1);
        return threadRepository.save(thread).getId();
    }

    private SlackThreadTestSupport.BoundConversation seedBoundConversation(long threadId) {
        Practice practice = SlackThreadTestSupport.newPractice(practiceVersions, workspace, "chan-practice");
        return SlackThreadTestSupport.seedBoundConversation(
                reviews,
                assignments,
                reviewItems,
                items,
                practiceResultRepository,
                feedbackRepository,
                feedbackEvidenceRepository,
                workspace.getId(),
                practice,
                threadId,
                accountId(owner));
    }
}
