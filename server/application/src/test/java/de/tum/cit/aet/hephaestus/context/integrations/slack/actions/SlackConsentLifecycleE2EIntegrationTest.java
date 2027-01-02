package de.tum.cit.aet.hephaestus.context.integrations.slack.actions;

import static de.tum.cit.aet.hephaestus.testconfig.SlackPostTestSupport.admittedPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelJoinActions;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentActions;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation.SlackConsentTestSupport;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.interactivity.SlackInteractivityHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.onboarding.SlackAppHomeService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEvent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelContent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackLooks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.StoredCheckFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Service-layer lifecycle test; HTTP authorization is covered by ConnectionChannelControllerIntegrationTest.
 * SlackConversationSchemaContractIntegrationTest covers the Liquibase schema.
 *
 * Ingest requires timestamps after consent, but review requires a settled thread.
 * The review fixture therefore uses aged timestamps independently of the live-ingest fixture. */
class SlackConsentLifecycleE2EIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {

    private static final String TEAM = "T1";
    private static final String C1 = "C1";
    private static final String C2 = "C2"; // sibling channel, must stay isolated from C1's erasures

    @Autowired
    PublishedCriteria publishedCriteria;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Autowired
    private SlackChannelConsentEventRepository consentEventRepository;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private Removals removals;

    @Autowired
    private SlackParticipantConsentRepository participantConsentRepository;

    @Autowired
    private SlackMessageRepository messageRepository;

    @Autowired
    private SlackThreadRepository threadRepository;

    private SlackMonitoredChannelRepository monitoredChannelRepositoryRows;
    private SlackChannelConsentEventRepository consentEventRepositoryRows;
    private SlackParticipantConsentRepository participantConsentRepositoryRows;
    private SlackMessageRepository messageRepositoryRows;
    private SlackThreadRepository threadRepositoryRows;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackChannelConsentEventRepository consentEventRepository,
            SlackParticipantConsentRepository participantConsentRepository,
            SlackMessageRepository messageRepository,
            SlackThreadRepository threadRepository) {
        monitoredChannelRepositoryRows = fixtures.asWorkspaceCaller(monitoredChannelRepository);
        consentEventRepositoryRows = fixtures.asWorkspaceCaller(consentEventRepository);
        participantConsentRepositoryRows = fixtures.asWorkspaceCaller(participantConsentRepository);
        messageRepositoryRows = fixtures.asWorkspaceCaller(messageRepository);
        threadRepositoryRows = fixtures.asWorkspaceCaller(threadRepository);
    }

    @Autowired
    private SlackThreadRemoval threadRemoval;

    @Autowired
    private ConversationFeedbackErasure conversationFeedbackErasure;

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    private ConversationContextLocks contextFence;

    @Autowired
    private FeedbackResponseRepository responses;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Autowired
    private AgentActions actions;

    @Autowired
    private ApplicationContext context;

    private ActionExecutor consentExecutor;

    private SlackThreadTestSupport support;
    private SlackMessageService slackMessageService;
    private SlackChannelConsentService consentService;
    private SlackIngestService ingestService;
    private SlackInteractivityHandler handler;

    @Autowired
    private ConnectionRepository connectionRepository;

    private long connectionId;
    private long workspaceId;
    private long u1MemberId;
    private long u2MemberId;
    private StoredCheckFixtures checks;

    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        support = new SlackThreadTestSupport(fixtureRows);

        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        long slackServerId = Objects.requireNonNull(identityProviderRepository
                .saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"))
                .getId());
        Workspace workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-e2e-lifecycle"));
        workspaceId = workspace.getId();
        u1MemberId = SlackThreadTestSupport.accountWithIdentity(accounts, identities, provider, 100L, "e2e-u1");
        memberships.createMembership(workspace, u1MemberId, Membership.WorkspaceRole.MEMBER);
        u2MemberId = SlackThreadTestSupport.accountWithIdentity(accounts, identities, provider, 200L, "e2e-u2");
        memberships.createMembership(workspace, u2MemberId, Membership.WorkspaceRole.MEMBER);

        MessageTeams teams = mock(MessageTeams.class);
        MessageHistory history = mock(MessageHistory.class);
        var grant = SlackThreadTestSupport.connect(connectionRepository, workspaceId, TEAM)
                .connection();
        connectionId = grant.connectionId();
        checks = new StoredCheckFixtures(context, fixtureRows, workspace, "e2e-practice");
        when(history.findStored(workspaceId))
                .thenReturn(List.of(new StoredTeam(workspaceId, connectionId, TEAM, null, false)));
        when(teams.findActive(workspaceId))
                .thenReturn(Optional.of(new MessageTeam(workspaceId, TEAM, null, grant, null)));
        ConnectionLocks locks = mock(ConnectionLocks.class);
        when(locks.holdActive(workspaceId, IntegrationKind.SLACK))
                .thenReturn(Optional.of(new LockedConnection(grant, 1L)));
        SlackConversationIdentityResolver identityResolver = mock(SlackConversationIdentityResolver.class);
        SlackRosterIdentityResolver roster = mock(SlackRosterIdentityResolver.class);
        when(roster.displayName(workspaceId, TEAM, "U1")).thenReturn(Optional.of("A person"));
        when(roster.humanAccountId(workspaceId, TEAM, "U1", "A person")).thenReturn(Optional.of(u1MemberId));
        when(roster.displayName(workspaceId, TEAM, "U2")).thenReturn(Optional.of("A person"));
        when(roster.humanAccountId(workspaceId, TEAM, "U2", "A person")).thenReturn(Optional.of(u2MemberId));
        when(identityResolver.resolveAccountId(workspaceId, TEAM, "U1")).thenReturn(Optional.of(u1MemberId));
        when(identityResolver.resolveAccountId(workspaceId, TEAM, "U2")).thenReturn(Optional.of(u2MemberId));
        when(identityResolver.resolveActiveAccountId(any(Long.class), any(), any()))
                .thenReturn(Optional.empty());

        slackMessageService = mock(SlackMessageService.class);
        when(slackMessageService.isConnected(workspaceId)).thenReturn(true);
        when(slackMessageService.lookupConversationDetailed(eq(workspaceId), any()))
                .thenAnswer(inv ->
                        new SlackMessageService.ConversationLookup.Found(new SlackMessageService.SlackConversationInfo(
                                inv.getArgument(1), "channel", false, true, false)));
        when(slackMessageService.postAdmitted(eq(workspaceId), any(), any()))
                .thenAnswer(admittedPost(inv -> new SlackMessageService.Posted(
                        inv.getArgument(1, SlackMessageService.Outgoing.class).channelId(),
                        Instant.now().getEpochSecond() + ".123456")));

        var erasure = new SlackChannelErasure(
                new SlackChannelLocks(workspaceLocks, monitoredChannelRepository),
                mock(StoredEvents.class),
                monitoredChannelRepository,
                mock(SlackChannelConsentEventRepository.class),
                new SlackChannelContent(
                        threadRepository, threadRemoval, modules, messageRepository, mock(SlackChannelMembers.class)),
                contextFence,
                mock(ConversationCopies.class),
                event -> {},
                (kind, refs) -> {});
        ingestService = new SlackIngestService(
                history,
                workspaceLocks,
                monitoredChannelRepository,
                new SlackChannelConsentGate(teams, monitoredChannelRepository),
                consentGate(),
                messageRepository,
                threadRepository,
                roster,
                erasure,
                /* conversationIngestEnabled */ true,
                new TransactionTemplate(transactionManager),
                (kind, refs) -> {});
        consentService = new SlackChannelConsentService(
                monitoredChannelRepository,
                consentEventRepository,
                erasure,
                slackMessageService,
                teams,
                locks,
                new SlackChannelLocks(workspaceLocks, monitoredChannelRepository),
                new TransactionTemplate(transactionManager),
                event -> {},
                new SlackChannelJoinActions(actions, consentEventRepository, mapper),
                new SlackConsentActions(actions, consentEventRepository, mapper));
        MessageHistory retention = mock(MessageHistory.class);
        when(retention.retentionDays(workspaceId)).thenReturn(OptionalInt.of(30));
        consentExecutor = ActionTestSupport.withAdapter(
                context,
                SlackConsentTestSupport.adapter(
                        slackMessageService,
                        new SlackChannelActivation(
                                monitoredChannelRepository,
                                consentEventRepository,
                                event -> {},
                                new SlackHistory(retention, new Retention(24, 90))),
                        context.getBean(Workspaces.class),
                        mapper));
        when(identityResolver.nativeSubject(any(), any()))
                .thenAnswer(invocation ->
                        new PersonIdentity(slackServerId, invocation.getArgument(1), invocation.getArgument(0)));
        handler = new SlackInteractivityHandler(
                mapper,
                identityResolver,
                mock(SlackAppHomeService.class),
                new SlackParticipantConsentService(
                        participantConsentRepository,
                        consentGate(),
                        (kind, refs) -> {},
                        new SlackChannelEvents(mock(StoredEvents.class), mapper),
                        new SlackPersonErasureService(
                                messageRepository,
                                threadRepository,
                                conversationFeedbackErasure,
                                mock(AgentActions.class),
                                mock(GitProviderRegistry.class),
                                contextFence,
                                event -> {},
                                identityResolver,
                                mock(SlackLooks.class),
                                mock(OwnerScope.class)),
                        removals,
                        identityResolver,
                        mock(SlackChannelMembers.class)),
                (kind, refs) -> {},
                mock(PersonDataCopyFence.class),
                event -> {},
                new SlackInteractiveReplyAdapter(slackMessageService));
    }

    private SlackParticipantConsentGate consentGate() {
        return new SlackParticipantConsentGate(participantConsentRepository, providers, removals);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheChannelWhenAnAdminRevokesConsentOrSlackDeletesIt(boolean deletedInSlack) {

        SlackMonitoredChannel registered = consentService
                .register(workspaceId, C1, "general", EventSteps.untracked())
                .channel();
        assertThat(registered.getConsentState()).isEqualTo(ConsentState.PENDING);
        assertThat(currentChannel(C1).getConsentAnnouncedAt()).isNull();
        consentService.register(workspaceId, C2, "random", EventSteps.untracked());

        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "pilot go");
        assertThat(currentChannel(C1).getConsentState()).isEqualTo(ConsentState.ACTIVATING);
        assertThat(currentChannel(C1).getConsentAnnouncedAt()).isNull();
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(
                        Instant.now().getEpochSecond() + ".000100", null, "U1", "not active yet"),
                EventSteps.untracked());
        assertThat(messageCount(C1)).isZero();
        ActionTestSupport.drain(consentExecutor, jdbcTemplate);
        assertThat(currentChannel(C1).getConsentState()).isEqualTo(ConsentState.ACTIVE);
        Instant announcedAt = currentChannel(C1).getConsentAnnouncedAt();
        assertThat(announcedAt).isNotNull();
        // Activation opens the monitoring period one retention window before the post.
        assertThat(currentChannel(C1).getIngestAfter()).isEqualTo(announcedAt.minus(Duration.ofDays(30)));

        var announcement = ArgumentCaptor.forClass(SlackMessageService.Outgoing.class);
        verify(slackMessageService).postAdmitted(eq(workspaceId), announcement.capture(), any());
        assertThat(announcement.getValue().channelId()).isEqualTo(C1);
        assertThat(announcement.getValue().threadTs()).isNull();
        assertThat(announcement.getValue().text())
                .contains("Hephaestus is now active in this channel")
                .contains("including recent ones from before this notice");
        assertThat(auditToStates(C1))
                .containsExactly(ConsentState.PENDING, ConsentState.ACTIVATING, ConsentState.ACTIVE);

        long announcedEpoch = announcedAt.getEpochSecond();
        String tsAfter = (announcedEpoch + 30) + ".000100";
        String tsBefore = (announcedEpoch - 300) + ".000100";
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(tsAfter, null, "U1", "after announcement"),
                EventSteps.untracked());
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(tsBefore, null, "U1", "earlier history"),
                EventSteps.untracked());
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, C1, tsAfter))
                .isTrue();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, C1, tsBefore))
                .isTrue();

        long baseSecond = Instant.now().getEpochSecond() - 1200; // 20 min ago → past quiescence
        String rootTs = baseSecond + ".000000";
        String lastTs = (baseSecond + 3) + ".000000";
        support.seedThread(workspaceId, C1, rootTs, lastTs, 4, "{" + u1MemberId + "," + u2MemberId + "}");
        for (long s = baseSecond; s <= baseSecond + 3; s++) {
            support.seedMessage(workspaceId, TEAM, C1, s + ".000000", s == baseSecond ? null : rootTs, "turn");
        }
        long settledThreadId = threadRepositoryRows
                .findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(workspaceId, TEAM, C1, rootTs)
                .orElseThrow()
                .getId();
        SlackThreadTestSupport.ThreadCheck u1Conv = checks.onThread(settledThreadId, u1MemberId);
        UUID u1Obs = u1Conv.checkId();
        UUID u1Response = u1Conv.responseId();
        SlackThreadTestSupport.ThreadCheck u2Conv = checks.onThread(settledThreadId, u2MemberId);
        UUID u2Obs = u2Conv.checkId();
        UUID u2Response = u2Conv.responseId();

        var candidate = threadRepositoryRows
                .findConsentedCandidateRow(workspaceId, settledThreadId)
                .orElseThrow();
        assertThat(candidate.getWorkspaceId()).isEqualTo(workspaceId);
        assertThat(candidate.getParticipantAccountIds()).containsExactlyInAnyOrder(u1MemberId, u2MemberId);

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        status -> handler.receive(SlackEventFixture.click(workspaceId, optOut("U1"), Instant.now())));
        assertThat(participantConsentRepositoryRows.blocksIngestion(workspaceId, TEAM, "U1"))
                .isTrue();
        String tsAfterOptOut = (announcedEpoch + 60) + ".000100";
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(tsAfterOptOut, null, "U1", "post opt-out"),
                EventSteps.untracked());
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, C1, tsAfterOptOut))
                .isFalse();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, C1, tsAfter))
                .isFalse();
        assertThat(participantIds(settledThreadId)).containsExactly(u2MemberId);
        assertThat(checks.has(u1Obs)).isFalse();
        assertThat(responses.findById(u1Response)).isEmpty();
        assertThat(checks.has(u2Obs)).isTrue();
        assertThat(responses.findById(u2Response)).isPresent();

        consentService.transition(workspaceId, C2, ConsentState.ACTIVE, "sibling active");
        ActionTestSupport.drain(consentExecutor, jdbcTemplate);
        support.seedThread(workspaceId, C2, "700.0", "700.0", 1, "{" + u2MemberId + "}");
        support.seedMessage(workspaceId, TEAM, C2, "700.0", null, "sibling msg");

        // A second delivery or a repeated admin request must leave the sibling and the audit history alone.
        for (int call = 0; call < 2; call++) {
            if (deletedInSlack)
                consentService.revokeForPlatformEvent(
                        workspaceId, C1, Instant.now(), "channel deleted in Slack", EventSteps.untracked());
            else consentService.transition(workspaceId, C1, ConsentState.REVOKED, "wind down");
        }
        assertThat(currentChannel(C1).getConsentState()).isEqualTo(ConsentState.REVOKED);
        assertThat(threadCount(C1)).isZero();
        assertThat(messageCount(C1)).isZero();
        assertThat(checks.has(u2Obs)).isFalse();
        assertThat(responses.findById(u2Response)).isEmpty();
        assertThat(auditToStates(C1))
                .containsExactly(
                        ConsentState.PENDING, ConsentState.ACTIVATING, ConsentState.ACTIVE, ConsentState.REVOKED);
        assertThat(currentChannel(C2).getConsentState()).isEqualTo(ConsentState.ACTIVE);
        assertThat(messageCount(C2)).isEqualTo(1);
    }

    @Test
    void retryConfirmsAnEarlierPostAndReadsTheHistory() {
        Instant postedAt = Instant.ofEpochSecond(Instant.now().getEpochSecond() - 3600);
        String postedTs = SlackTs.ofInstant(postedAt);
        var marker = UUID.randomUUID();
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setServerId(WorkFixtures.slackServer(workspaceId));
        channel.setConnectionId(connectionId);
        channel.setSlackTeamId(TEAM);
        channel.setSlackChannelId(C1);
        channel.setConsentState(ConsentState.FAILED);
        channel.setConsentAnnouncementId(marker);
        monitoredChannelRepositoryRows.saveAndFlush(channel);
        for (var transition : List.of(
                new SlackChannelConsentEvent(workspaceId, C1, null, ConsentState.PENDING, null, null),
                new SlackChannelConsentEvent(
                        workspaceId, C1, ConsentState.PENDING, ConsentState.ACTIVATING, null, null),
                new SlackChannelConsentEvent(
                        workspaceId, C1, ConsentState.ACTIVATING, ConsentState.FAILED, null, null))) {
            fixtureRows.update(
                    """
                    INSERT INTO slack.channel_consent_event(workspace_id,slack_channel_id,from_state,to_state,created_at)
                    VALUES (?,?,?,?,?)
                    """,
                    workspaceId,
                    C1,
                    transition.getFromState() == null
                            ? null
                            : Objects.requireNonNull(transition.getFromState()).name(),
                    transition.getToState().name(),
                    Timestamp.from(postedAt.minusSeconds(1)));
        }
        when(slackMessageService.readWorkspaceMessages(eq(workspaceId), eq(C1), any(), any(), any(), eq(20)))
                .thenReturn(new SlackMessageService.Matches(List.of(postedTs), false));

        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "retry after bot re-invited");
        ActionTestSupport.drain(consentExecutor, jdbcTemplate);

        var active = currentChannel(C1);
        assertThat(active.getConsentState()).isEqualTo(ConsentState.ACTIVE);
        assertThat(active.getConsentAnnouncedAt()).isEqualTo(postedAt);
        Instant historyFrom = postedAt.minus(Duration.ofDays(30));
        assertThat(active.getIngestAfter()).isEqualTo(historyFrom);
        assertThat(active.getLastHistorySyncedTs()).isEqualTo(SlackTs.ofInstant(historyFrom));
        verify(slackMessageService, never()).postAdmitted(eq(workspaceId), any(), any());
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(
                        SlackTs.ofInstant(historyFrom.minusSeconds(1)), null, "U1", "older than retention"),
                EventSteps.untracked());
        assertThat(messageCount(C1)).isZero();
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(
                        SlackTs.ofInstant(postedAt.minusSeconds(1800)), null, "U1", "before the notice"),
                EventSteps.untracked());
        assertThat(messageCount(C1)).isEqualTo(1);
    }

    @Test
    void aRetryFindsTheAnnouncementOfTheActivationThatFailedAndPostsNoOther() {
        var slackChannel = new ArrayList<Message>();
        var readable = new AtomicBoolean();
        loseTheReceiptOfEveryPost(slackChannel, readable);
        consentService.register(workspaceId, C1, "general", EventSteps.untracked());
        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "pilot go");
        runUntilTheActivationEnds();
        assertThat(currentChannel(C1).getConsentState()).isEqualTo(ConsentState.FAILED);
        assertThat(slackChannel).hasSize(1);

        readable.set(true);
        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "history permission restored");
        runUntilTheActivationEnds();

        assertThat(slackChannel).hasSize(1);
        String postedTs = slackChannel.getFirst().getTs();
        var active = currentChannel(C1);
        assertThat(active.getConsentState()).isEqualTo(ConsentState.ACTIVE);
        assertThat(SlackTs.ofInstant(Objects.requireNonNull(active.getConsentAnnouncedAt())))
                .isEqualTo(postedTs);
        verify(slackMessageService).updateOwnMessage(eq(workspaceId), eq(TEAM), eq(C1), eq(postedTs), any(), any());
    }

    @Test
    void aRetryThatCannotReadTheHistoryPostsNothingAndStaysFailed() {
        var slackChannel = new ArrayList<Message>();
        loseTheReceiptOfEveryPost(slackChannel, new AtomicBoolean());
        consentService.register(workspaceId, C1, "general", EventSteps.untracked());
        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "pilot go");
        runUntilTheActivationEnds();

        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "retry");
        runUntilTheActivationEnds();

        assertThat(slackChannel).hasSize(1);
        assertThat(currentChannel(C1).getConsentState()).isEqualTo(ConsentState.FAILED);
        assertThat(currentChannel(C1).getIngestAfter()).isNull();
    }

    @Test
    void aRetryIgnoresTheAnnouncementFromBeforeTheChannelWasRemoved() {
        var slackChannel = new ArrayList<Message>();
        var readable = new AtomicBoolean();
        loseTheReceiptOfEveryPost(slackChannel, readable);
        consentService.register(workspaceId, C1, "general", EventSteps.untracked());
        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "pilot go");
        runUntilTheActivationEnds();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        status -> consentService.transition(workspaceId, C1, ConsentState.REVOKED, "removed"));
        consentService.register(workspaceId, C1, "general", EventSteps.untracked());
        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "added again");
        runUntilTheActivationEnds();
        assertThat(slackChannel).hasSize(2);

        readable.set(true);
        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "retry");
        runUntilTheActivationEnds();

        assertThat(slackChannel).hasSize(2);
        assertThat(currentChannel(C1).getConsentState()).isEqualTo(ConsentState.ACTIVE);
        assertThat(SlackTs.ofInstant(Objects.requireNonNull(currentChannel(C1).getConsentAnnouncedAt())))
                .isEqualTo(slackChannel.getLast().getTs());
    }

    /** Slack stores each post and loses its answer. A search runs the real predicate on what Slack stored. */
    private void loseTheReceiptOfEveryPost(List<Message> slackChannel, AtomicBoolean readable) {
        when(slackMessageService.postAdmitted(eq(workspaceId), any(), any())).thenAnswer(admittedPost(inv -> {
            var message = new Message();
            message.setTs((Instant.now().getEpochSecond() + slackChannel.size()) + ".123456");
            message.setMetadata(
                    inv.getArgument(1, SlackMessageService.Outgoing.class).metadata());
            slackChannel.add(message);
            throw new SlackSendException(workspaceId, C1, "transport_failure");
        }));
        when(slackMessageService.readWorkspaceMessages(eq(workspaceId), eq(C1), any(), any(), any(), eq(20)))
                .thenAnswer(inv -> {
                    if (!readable.get()) throw new SlackSendException(workspaceId, C1, "missing_scope");
                    Predicate<Message> matches = inv.getArgument(4);
                    return new SlackMessageService.Matches(
                            slackChannel.stream()
                                    .filter(matches)
                                    .map(Message::getTs)
                                    .toList(),
                            false);
                });
    }

    /** Runs every attempt of the action without the wait between them. */
    private void runUntilTheActivationEnds() {
        for (int attempt = 0;
                attempt < 5 && currentChannel(C1).getConsentState() == ConsentState.ACTIVATING;
                attempt++) {
            fixtureRows.update(
                    "UPDATE agent_action SET leased_until = now() - interval '1 second', next_attempt_at = now()"
                            + " WHERE workspace_id = ? AND state = 'EXECUTING'",
                    workspaceId);
            ActionTestSupport.drain(consentExecutor, jdbcTemplate);
        }
    }

    @Test
    void delayedReplyToAnOldThreadIsStoredAfterReconciliationAdvancedPastIt() {
        consentService.register(workspaceId, C1, "general", EventSteps.untracked());
        consentService.transition(workspaceId, C1, ConsentState.ACTIVE, "pilot go");
        ActionTestSupport.drain(consentExecutor, jdbcTemplate);
        var active = currentChannel(C1);
        assertThat(active.getConsentState()).isEqualTo(ConsentState.ACTIVE);
        Instant ingestAfter = Objects.requireNonNull(active.getIngestAfter());

        // A completed reconciliation window moves the watermark past a reply that Slack delivers late.
        long replyEpoch = ingestAfter.getEpochSecond() + 30;
        String oldRootTs = (ingestAfter.getEpochSecond() - 3600) + ".000100";
        String replyTs = replyEpoch + ".000200";
        String watermark = (replyEpoch + 300) + ".000000";
        assertThat(monitoredChannelRepositoryRows.advanceHistoryWatermark(
                        workspaceId, C1, watermark, ingestAfter.plusSeconds(300)))
                .isEqualTo(1);
        assertThat(currentChannel(C1).getLastHistorySyncedTs()).isEqualTo(watermark);

        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(replyTs, oldRootTs, "U1", "late reply to an old thread"),
                EventSteps.untracked());

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, C1, replyTs))
                .isTrue();
        assertThat(fixtureRows.queryForObject(
                        "SELECT slack_thread_ts FROM slack.message "
                                + "WHERE workspace_id = ? AND slack_channel_id = ? AND slack_ts = ?",
                        String.class,
                        workspaceId,
                        C1,
                        replyTs))
                .isEqualTo(oldRootTs);
        // The floor is the monitoring period, not the watermark: a reply from before activation still stays out.
        String beforePeriodTs = (ingestAfter.getEpochSecond() - 60) + ".000300";
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(beforePeriodTs, oldRootTs, "U1", "written before monitoring"),
                EventSteps.untracked());
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(
                        workspaceId, C1, beforePeriodTs))
                .isFalse();
    }

    @Test
    void shouldRejectTheConsentOfAnotherTeamWithTheSameChannelId() {
        Instant floor = Instant.now().minusSeconds(60);
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setServerId(WorkFixtures.slackServer(workspaceId));
        channel.setSlackTeamId("TOTHER");
        channel.setConnectionId(connectionId);
        channel.setSlackChannelId(C1);
        channel.setConsentState(ConsentState.ACTIVE);
        channel.setConsentAnnouncedAt(floor);
        channel.setIngestAfter(floor);
        monitoredChannelRepositoryRows.saveAndFlush(channel);

        assertThat(monitoredChannelRepositoryRows.findConsentState(workspaceId, connectionId, "TOTHER", C1))
                .contains(ConsentState.ACTIVE);
        assertThat(monitoredChannelRepositoryRows.findConsentState(workspaceId, connectionId, TEAM, C1))
                .isEmpty();
        assertThat(monitoredChannelRepositoryRows.findConsentAnnouncedAt(workspaceId, TEAM, C1))
                .isEmpty();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> ingestService.tombstoneMessage(
                        new Receiver(workspaceId, connectionId),
                        TEAM,
                        C1,
                        new SlackIngestService.Deletion("1790000000.000100", null),
                        EventSteps.untracked()));
        assertThat(messageRepositoryRows.countByWorkspaceId(workspaceId)).isZero();
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(
                        SlackTs.ofInstant(floor.plusSeconds(30)), null, "U1", "another team"),
                EventSteps.untracked());
        assertThat(messageCount(C1)).isZero();
    }

    @Test
    void aStoredMonitoringFloorWithoutADisclosureDoesNotPermitIngestion() {
        Instant floor = Instant.now().minusSeconds(60);
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setServerId(WorkFixtures.slackServer(workspaceId));
        channel.setConnectionId(connectionId);
        channel.setSlackTeamId(TEAM);
        channel.setSlackChannelId(C1);
        channel.setConsentState(ConsentState.ACTIVE);
        channel.setIngestAfter(floor);
        monitoredChannelRepositoryRows.saveAndFlush(channel);

        assertThat(monitoredChannelRepositoryRows.readIngestAfter(workspaceId, C1))
                .isEmpty();
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                C1,
                new SlackIngestService.ChannelMessage(
                        SlackTs.ofInstant(floor.plusSeconds(30)), null, "U1", "no disclosure was posted"),
                EventSteps.untracked());
        assertThat(messageCount(C1)).isZero();
    }

    private long threadCount(String channelId) {
        Long n = fixtureRows.queryForObject(
                "SELECT count(*) FROM slack.thread WHERE workspace_id = ? AND slack_channel_id = ?",
                Long.class,
                workspaceId,
                channelId);
        return n == null ? 0 : n;
    }

    private ObjectNode optOut(String slackUserId) {
        ObjectNode payload = mapper.createObjectNode();
        payload.put("type", "block_actions");
        payload.putObject("team").put("id", TEAM);
        payload.putObject("user").put("id", slackUserId);
        payload.putObject("channel").put("id", C1);
        ArrayNode actions = payload.putArray("actions");
        ObjectNode action = actions.addObject();
        action.put("action_id", SlackAppHomeService.ACTION_CHANNEL_MESSAGES_OPT_OUT);
        action.put("value", "false");
        return payload;
    }

    private SlackMonitoredChannel currentChannel(String channelId) {
        return monitoredChannelRepositoryRows
                .findByWorkspaceIdAndSlackChannelId(workspaceId, channelId)
                .orElseThrow();
    }

    private List<ConsentState> auditToStates(String channelId) {
        return consentEventRepositoryRows
                .findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(workspaceId, channelId)
                .stream()
                .map(e -> e.getToState())
                .toList();
    }

    private List<Long> participantIds(long threadId) {
        Long[] ids = fixtureRows.queryForObject(
                "SELECT participant_account_ids FROM slack.thread WHERE id = ?",
                (rs, n) -> (Long[]) rs.getArray(1).getArray(),
                threadId);
        return List.of(ids);
    }

    private long messageCount(String channelId) {
        Long n = fixtureRows.queryForObject(
                "SELECT count(*) FROM slack.message WHERE workspace_id = ? AND slack_channel_id = ?",
                Long.class,
                workspaceId,
                channelId);
        return n == null ? 0 : n;
    }
}
