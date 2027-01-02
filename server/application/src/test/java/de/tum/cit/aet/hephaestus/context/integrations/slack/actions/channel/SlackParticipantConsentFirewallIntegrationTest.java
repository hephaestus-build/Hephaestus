package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackDataEraser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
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
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackLooks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real-Postgres proof of the person-level ingestion firewall (the #1-defect fix). With the capability on and the
 * channel {@code ACTIVE}, an author who opted OUT of ingestion has their message dropped, while a non-opted-out
 * author on the SAME channel is stored — the composed gate is
 * {@code capability AND channel==ACTIVE AND NOT ingestionOptedOut(workspace, author)}. Then opting the person back
 * in re-allows their ingest. The assertions fail if the person firewall is removed (the opted-out author's message
 * would be stored).
 */
class SlackParticipantConsentFirewallIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {

    private static final String TEAM = "T1";
    private static final String CHANNEL = "C1";
    private static final String OPTED_OUT_USER = "UOUT";
    private static final String ALLOWED_USER = "UOK";

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SlackMessageRepository messageRepository;

    @Autowired
    private SlackThreadRepository threadRepository;

    @Autowired
    private SlackThreadRemoval threadRemoval;

    @Autowired
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private Removals removals;

    @Autowired
    private SlackParticipantConsentRepository participantConsentRepository;

    private SlackMessageRepository messageRepositoryRows;
    private SlackThreadRepository threadRepositoryRows;
    private SlackMonitoredChannelRepository monitoredChannelRepositoryRows;
    private SlackParticipantConsentRepository participantConsentRepositoryRows;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMessageRepository messageRepository,
            SlackThreadRepository threadRepository,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackParticipantConsentRepository participantConsentRepository) {
        messageRepositoryRows = fixtures.asWorkspaceCaller(messageRepository);
        threadRepositoryRows = fixtures.asWorkspaceCaller(threadRepository);
        monitoredChannelRepositoryRows = fixtures.asWorkspaceCaller(monitoredChannelRepository);
        participantConsentRepositoryRows = fixtures.asWorkspaceCaller(participantConsentRepository);
    }

    @Autowired
    private ConversationFeedbackErasure conversationFeedbackErasure;

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    private ConversationContextLocks contextFence;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private ProviderEventStore eventStore;

    @Autowired
    private StoredEvents storedEvents;

    @Autowired
    private SlackDataEraser dataEraser;

    @Autowired
    private SlackLooks looks;

    @Autowired
    private OwnerScope owners;

    private MessageTeams teams;
    private MessageHistory history;
    private SlackRosterIdentityResolver identityResolver;
    private SlackIngestService ingestService;
    private long workspaceId;
    private long connectionId;
    private long humanAccountId;

    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        Workspace workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-person-firewall"));
        workspaceId = workspace.getId();

        // Channel is ACTIVE (the admin/channel gate is open) so only the person firewall can differ the two authors.
        SlackMonitoredChannel channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setServerId(WorkFixtures.slackServer(workspaceId));
        var source = SlackThreadTestSupport.connect(connectionRepository, workspaceId, TEAM);
        connectionId = source.connection().connectionId();
        channel.setConnectionId(connectionId);
        channel.setSlackTeamId(TEAM);
        channel.setSlackChannelId(CHANNEL);
        channel.setConsentState(ConsentState.ACTIVE);
        // Announced well before every test message ts (100.1 / 200.1 / 300.1), so the forward-only ingest invariant
        // (ts > ingest_after) is satisfied and only the person firewall differentiates the two authors.
        channel.setConsentAnnouncedAt(Instant.ofEpochSecond(1));
        channel.setIngestAfter(Instant.ofEpochSecond(1));
        monitoredChannelRepositoryRows.save(channel);

        // The two resolvers are pure lookups — mocked so the test exercises the REAL gates + REAL persistence.
        teams = mock(MessageTeams.class);
        when(teams.findActive(workspaceId)).thenReturn(Optional.of(source));
        history = mock(MessageHistory.class);
        when(history.findStored(workspaceId))
                .thenReturn(List.of(new StoredTeam(workspaceId, connectionId, TEAM, null, false)));
        identityResolver = mock(SlackRosterIdentityResolver.class);
        humanAccountId = Objects.requireNonNull(
                accounts.save(new Account("Allowed human")).getId());
        memberships.createMembership(workspace, humanAccountId, Membership.WorkspaceRole.MEMBER);
        when(identityResolver.displayName(anyLong(), any(), any())).thenReturn(Optional.of("A person"));
        when(identityResolver.humanAccountId(anyLong(), any(), any(), any())).thenReturn(Optional.of(humanAccountId));

        ingestService = service(messageRepository);
    }

    private SlackChannelErasure channelErasure(SlackMessageRepository messages) {
        return new SlackChannelErasure(
                new SlackChannelLocks(workspaceLocks, monitoredChannelRepository),
                storedEvents,
                monitoredChannelRepository,
                mock(SlackChannelConsentEventRepository.class),
                new SlackChannelContent(
                        threadRepository, threadRemoval, modules, messages, mock(SlackChannelMembers.class)),
                contextFence,
                mock(ConversationCopies.class),
                event -> {},
                (kind, refs) -> {});
    }

    private SlackIngestService service(SlackMessageRepository messages) {
        return new SlackIngestService(
                history,
                workspaceLocks,
                monitoredChannelRepository,
                new SlackChannelConsentGate(teams, monitoredChannelRepository),
                consentGate(),
                messages,
                threadRepository,
                identityResolver,
                channelErasure(messages),
                /* conversationIngestEnabled */ true,
                new TransactionTemplate(transactionManager),
                (kind, refs) -> {});
    }

    private SlackParticipantConsentGate consentGate() {
        return new SlackParticipantConsentGate(participantConsentRepository, providers, removals);
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void shouldRequireANewerChoiceOnTheExactTeamAfterAMigratedRefusal() {
        var time = Instant.parse("2026-01-02T00:00:00Z");
        String before = SlackTs.ofInstant(time.minusSeconds(1));
        String after = SlackTs.ofInstant(time.plusSeconds(2));
        for (String ts : List.of(before, after))
            messageRepositoryRows.insertIfAbsent(workspaceId, TEAM, CHANNEL, ts, null, ALLOWED_USER, null, "Stored");
        fixtureRows.update(
                """
            INSERT INTO slack.participant_consent (workspace_id,slack_team_id,slack_user_id,ingestion_opted_out,decided_at)
            VALUES (?,?,?,true,?), (?,'TOTHER',?,true,?)
            """,
                workspaceId,
                TEAM,
                ALLOWED_USER,
                Timestamp.from(time),
                workspaceId,
                ALLOWED_USER,
                Timestamp.from(time));
        var decisions = consentService();
        assertThat(decisions.recordChannelMessageOptIn(workspaceId, TEAM, ALLOWED_USER, time))
                .isFalse();
        assertThat(consentGate().ingestionAllowed(workspaceId, TEAM, ALLOWED_USER))
                .isFalse();
        assertThat(messageRepositoryRows.countVisibleTurns(workspaceId, TEAM, CHANNEL, after))
                .isZero();
        assertThat(decisions.recordChannelMessageOptIn(workspaceId, TEAM, ALLOWED_USER, time.plusSeconds(1)))
                .isTrue();
        assertThat(consentGate().ingestionAllowed(workspaceId, TEAM, ALLOWED_USER))
                .isTrue();
        assertThat(consentGate().ingestionAllowed(workspaceId, "TOTHER", ALLOWED_USER))
                .isFalse();
        assertThat(participantConsentRepositoryRows.withholdsCopy(workspaceId, TEAM, ALLOWED_USER, time))
                .isTrue();
        assertThat(participantConsentRepositoryRows.withholdsCopy(workspaceId, TEAM, ALLOWED_USER, time.plusSeconds(2)))
                .isFalse();
        assertThat(messageRepositoryRows.countVisibleTurns(workspaceId, TEAM, CHANNEL, before))
                .isZero();
        assertThat(messageRepositoryRows.applyEdit(workspaceId, TEAM, CHANNEL, before, "Edited", time.plusSeconds(3)))
                .isOne();
        assertThat(messageRepositoryRows.countVisibleTurns(workspaceId, TEAM, CHANNEL, before))
                .isZero();
        assertThat(messageRepositoryRows.countVisibleTurns(workspaceId, TEAM, CHANNEL, after))
                .isOne();
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void sameNativeUserOnAnotherTeamKeepsTheirDecisionAndMessages() {
        var time = Instant.parse("2026-01-02T00:00:00Z");
        participantConsentRepositoryRows.decide(workspaceId, "TOTHER", OPTED_OUT_USER, false, time);
        messageRepositoryRows.insertIfAbsent(
                workspaceId, "TOTHER", CHANNEL, "100.1", null, OPTED_OUT_USER, null, "other team");
        consentService().recordChannelMessageOptOut(workspaceId, TEAM, List.of(OPTED_OUT_USER), null, time);
        assertThat(consentGate().ingestionAllowed(workspaceId, TEAM, OPTED_OUT_USER))
                .isFalse();
        assertThat(consentGate().ingestionAllowed(workspaceId, "TOTHER", OPTED_OUT_USER))
                .isTrue();
        assertThat(messageRepositoryRows.findIdOf(workspaceId, "TOTHER", CHANNEL, "100.1"))
                .isPresent();
    }

    @Test
    void shouldLockTheInboxBeforeChannelRowsDuringAdminErasure() throws Exception {
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, ALLOWED_USER, "message before erasure"),
                EventSteps.untracked());
        long event = StoredEventHandling.leased(eventStore, jdbcTemplate, workspaceId, "slack.T1.C1.message");
        var tx = new TransactionTemplate(transactionManager);
        var handler = HeldTransaction.holdIn(tx, jdbcTemplate, () -> eventStore.claimStep(event, 1, "persist"));
        var erasure = CompletableFuture.runAsync(OrganizationJobs.capture(() -> tx.executeWithoutResult(status ->
                channelErasure(messageRepository).erase(workspaceId, CHANNEL, Instant.now(), EventSteps.untracked()))));
        handler.commitAfter(
                erasure,
                () -> tx.executeWithoutResult(status -> {
                    // The eraser waits for the event without already holding the rows the handler can still write.
                    assertThat(fixtureRows.queryForList(
                                    "SELECT id FROM slack.message WHERE workspace_id=? AND slack_channel_id=? AND"
                                            + " slack_ts=? FOR UPDATE NOWAIT",
                                    Long.class,
                                    workspaceId,
                                    CHANNEL,
                                    "100.1"))
                            .hasSize(1);
                }));
        erasure.get(10, TimeUnit.SECONDS);
        assertThat(fixtureRows.queryForObject("SELECT count(*) FROM provider_event WHERE id=?", Long.class, event))
                .isZero();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE workspace_id=? AND slack_channel_id=? AND slack_ts=?",
                        Long.class,
                        workspaceId,
                        CHANNEL,
                        "100.1"))
                .isZero();
    }

    @ParameterizedTest
    @EnumSource
    void shouldEraseAMessageThatWasBeingStoredWhenItsChannelIsErased(ChannelEnd end) throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var ingest = HeldTransaction.holdIn(
                tx,
                jdbcTemplate,
                () -> ingestService.ingestChannelMessage(
                        new Receiver(workspaceId, connectionId),
                        TEAM,
                        CHANNEL,
                        new SlackIngestService.ChannelMessage("100.1", null, null, "in-flight message"),
                        EventSteps.untracked()));
        var erasure = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> tx.executeWithoutResult(status -> erase(end))));
        ingest.commitAfter(erasure, () -> assertThat(erasure).isNotDone());
        erasure.get(10, TimeUnit.SECONDS);

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource
    void shouldStoreNoMessageWhenItsChannelIsErasedFirst(ChannelEnd end) throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var erasure = HeldTransaction.holdIn(tx, jdbcTemplate, () -> erase(end));
        var ingest = CompletableFuture.runAsync(OrganizationJobs.capture(() -> ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, ALLOWED_USER, "late message"),
                EventSteps.untracked())));
        erasure.commitAfter(ingest, () -> assertThat(ingest).isNotDone());
        ingest.get(10, TimeUnit.SECONDS);

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
    }

    /** A purge locks the workspace before the channels, so a write that held the channel first would deadlock with it. */
    @ParameterizedTest
    @EnumSource
    void shouldWaitForAWorkspacePurgeBeforeItHoldsTheChannel(ChannelWrite write) throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var purge = HeldTransaction.holdIn(
                tx,
                jdbcTemplate,
                () -> assertThat(workspaceLocks.lock(workspaceId)).isPresent(),
                () -> dataEraser.eraseWorkspace(workspaceId));
        var late = CompletableFuture.runAsync(OrganizationJobs.capture(() -> tx.executeWithoutResult(status -> {
            switch (write) {
                case MESSAGE ->
                    ingestService.ingestChannelMessage(
                            new Receiver(workspaceId, connectionId),
                            TEAM,
                            CHANNEL,
                            new SlackIngestService.ChannelMessage("100.1", null, null, "late message"),
                            EventSteps.untracked());
                case DELETION ->
                    ingestService.tombstoneMessage(
                            new Receiver(workspaceId, connectionId),
                            TEAM,
                            CHANNEL,
                            new SlackIngestService.Deletion("100.1", null),
                            EventSteps.untracked());
            }
        })));
        purge.commitAfter(late, () -> assertThat(late).isNotDone());
        late.get(10, TimeUnit.SECONDS);

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
    }

    private enum ChannelWrite {
        MESSAGE,
        DELETION
    }

    private enum ChannelEnd {
        CHANNEL_REMOVED,
        SLACK_DISCONNECTED
    }

    private void erase(ChannelEnd end) {
        switch (end) {
            case CHANNEL_REMOVED ->
                channelErasure(messageRepository).erase(workspaceId, CHANNEL, Instant.now(), EventSteps.untracked());
            case SLACK_DISCONNECTED -> dataEraser.eraseWorkspace(workspaceId);
        }
    }

    @Test
    void shouldEraseAnIngestThatWasAlreadyWritingWhenThePersonOptedOut() throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var ingest = HeldTransaction.holdIn(
                tx,
                jdbcTemplate,
                () -> ingestService.ingestChannelMessage(
                        new Receiver(workspaceId, connectionId),
                        TEAM,
                        CHANNEL,
                        new SlackIngestService.ChannelMessage("100.1", null, ALLOWED_USER, "in-flight message"),
                        EventSteps.untracked()));
        var consent = consentService();
        var withdrawal = CompletableFuture.runAsync(OrganizationJobs.capture(() -> tx.executeWithoutResult(status ->
                consent.recordChannelMessageOptOut(workspaceId, TEAM, List.of(ALLOWED_USER), null, Instant.now()))));
        ingest.commitAfter(withdrawal, () -> assertThat(withdrawal).isNotDone());
        withdrawal.get(10, TimeUnit.SECONDS);

        assertThat(participantConsentRepositoryRows.blocksIngestion(workspaceId, TEAM, ALLOWED_USER))
                .isTrue();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
        assertThat(threadRepositoryRows.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
                        workspaceId, TEAM, CHANNEL, "100.1"))
                .hasValueSatisfying(
                        thread -> assertThat(thread.getParticipantAccountIds()).isEmpty());
    }

    /** An opt-out deletes the messages, so the threads are read before. */
    @Test
    void shouldKnowTheThreadsThatAPersonWroteIn() {
        var slack = new SlackThreadTestSupport(fixtureRows, connectionId);
        slack.seedThread(workspaceId, CHANNEL, "1795680000.000000", "1795680000.000000", 1, "{}");
        long theirs = slack.seedThread(workspaceId, CHANNEL, "1795680900.000000", "1795680960.000000", 2, "{}")
                .itemId();
        fixtureRows.update("""
                INSERT INTO slack.message
                    (workspace_id,connection_id,slack_team_id,slack_channel_id,slack_ts,slack_thread_ts,author_slack_user_id,text)
                VALUES (?,?,'T1','C1','1795680900.000000',NULL,'UOUT','First'),
                    (?,?,'T1','C1','1795680960.000000','1795680900.000000','UOUT','Second'),
                    (?,?,'T1','C1','1795680000.000000',NULL,'UOK','Of somebody else')
                """, workspaceId, connectionId, workspaceId, connectionId, workspaceId, connectionId);

        var written = new TransactionTemplate(transactionManager).execute(_ -> {
            owners.ofWorkspaceJob(workspaceId);
            return looks.written(workspaceId, TEAM, OPTED_OUT_USER, null);
        });

        assertThat(written).isEqualTo(Map.of(theirs, Instant.ofEpochSecond(1795680900)));
    }

    private SlackParticipantConsentService consentService() {
        long slackServerId = WorkFixtures.slackServer(workspaceId);
        var subjects = mock(SlackConversationIdentityResolver.class);
        when(subjects.resolveLinkHolderAccountId(TEAM, ALLOWED_USER)).thenReturn(Optional.of(humanAccountId));
        when(subjects.nativeSubject(eq(TEAM), any()))
                .thenAnswer(call -> new PersonIdentity(slackServerId, call.getArgument(1), TEAM));
        return new SlackParticipantConsentService(
                participantConsentRepository,
                consentGate(),
                (kind, refs) -> {},
                new SlackChannelEvents(storedEvents, JsonMapper.builder().build()),
                new SlackPersonErasureService(
                        messageRepository,
                        threadRepository,
                        conversationFeedbackErasure,
                        mock(AgentActions.class),
                        mock(GitProviderRegistry.class),
                        contextFence,
                        event -> {},
                        subjects,
                        mock(SlackLooks.class),
                        mock(OwnerScope.class)),
                removals,
                subjects,
                mock(SlackChannelMembers.class));
    }

    /** The opt-out takes the events before the messages, as the handler of an edit does. */
    @Test
    void shouldEraseAnEditThatWasAlreadyWritingWhenThePersonOptedOut() throws Exception {
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, ALLOWED_USER, "words"),
                EventSteps.untracked());
        long event = leasedEdit(TEAM);
        long otherTeam = leasedEdit("T2");
        var consent = consentService();
        var tx = new TransactionTemplate(transactionManager);
        var edit = HeldTransaction.holdIn(
                tx,
                jdbcTemplate,
                () -> eventStore.claimStep(event, 1, "slack.message.edit"),
                () -> messageRepositoryRows.applyEdit(
                        workspaceId, "T1", CHANNEL, "100.1", "edited words", Instant.ofEpochSecond(101)));

        var withdrawal = CompletableFuture.runAsync(OrganizationJobs.capture(
                () -> tx.executeWithoutResult(status -> consent.recordChannelMessageOptOut(
                        workspaceId, TEAM, List.of(OPTED_OUT_USER, ALLOWED_USER), null, Instant.now()))));
        edit.commitAfter(withdrawal, () -> assertThat(withdrawal).isNotDone());
        withdrawal.get(10, TimeUnit.SECONDS);

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
        assertThat(fixtureRows.queryForObject(
                        "SELECT state || '/' || length(payload) FROM provider_event WHERE id = ?", String.class, event))
                .isEqualTo("DONE/0");
        assertThat(fixtureRows.queryForObject(
                        "SELECT state='LEASED' AND length(payload)>0 FROM provider_event WHERE id = ?",
                        Boolean.class,
                        otherTeam))
                .isTrue();
    }

    private long leasedEdit(String team) {
        long event = StoredEventHandling.leased(
                eventStore, jdbcTemplate, workspaceId, "slack." + team + "." + CHANNEL + ".message");
        String payload = """
                {"team_id":"%s","event":{"type":"message","channel":"%s","subtype":"message_changed","message":{"user":"%s"}}}
                """.formatted(team, CHANNEL, ALLOWED_USER);
        fixtureRows.update("UPDATE provider_event SET payload = convert_to(?, 'UTF8') WHERE id = ?", payload, event);
        return event;
    }

    @Test
    void shouldFinishAnEditAfterItsBaseInsertCommittedAndRecordBothSteps() {
        var faultingMessages = mock(SlackMessageRepository.class, delegatesTo(messageRepository));
        Instant editedAt = Instant.ofEpochSecond(201);
        doThrow(new IllegalStateException("edit transaction failed"))
                .when(faultingMessages)
                .applyEdit(workspaceId, "T1", CHANNEL, "200.1", "edited body", editedAt);
        var interrupted = service(faultingMessages);
        var edit = new SlackIngestService.Edit("200.1", null, ALLOWED_USER, "edited body", "201.0");
        long delivery = StoredEventHandling.leased(eventStore, jdbcTemplate, workspaceId, "slack.T1.C1.message");

        assertThatThrownBy(() -> StoredEventHandling.dispatch(
                        inbox,
                        delivery,
                        1,
                        Instant.now(),
                        attempt -> interrupted.editMessage(
                                new Receiver(workspaceId, connectionId), TEAM, CHANNEL, edit, attempt)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "200.1"))
                .isTrue();
        assertThat(fixtureRows.queryForObject(
                        "SELECT edited_at FROM slack.message WHERE workspace_id = ? AND slack_channel_id = ? AND"
                                + " slack_ts = ?",
                        Timestamp.class,
                        workspaceId,
                        CHANNEL,
                        "200.1"))
                .isNull();

        StoredEventHandling.dispatch(
                inbox,
                delivery,
                1,
                Instant.now(),
                attempt -> ingestService.editMessage(
                        new Receiver(workspaceId, connectionId), TEAM, CHANNEL, edit, attempt));
        assertThat(fixtureRows.queryForObject(
                        "SELECT edited_at FROM slack.message WHERE workspace_id = ? AND slack_channel_id = ? AND"
                                + " slack_ts = ?",
                        Timestamp.class,
                        workspaceId,
                        CHANNEL,
                        "200.1"))
                .isEqualTo(Timestamp.from(editedAt));
        verify(identityResolver, times(1)).humanAccountId(workspaceId, TEAM, ALLOWED_USER, "A person");
        assertThat(fixtureRows.queryForList(
                        "SELECT step_name FROM provider_event_step WHERE event_id = ?", String.class, delivery))
                .containsExactlyInAnyOrder("slack.message.ingest", "slack.message.edit");
    }

    @Test
    @DisplayName("an opted-out author is not stored; a non-opted-out author on the same ACTIVE channel is")
    void personFirewall_dropsOptedOutAuthor_keepsAllowedAuthor() {
        // The message at 100.1 comes after the opt-out. The history cutoff alone must not reject it.
        participantConsentRepositoryRows.decide(workspaceId, TEAM, OPTED_OUT_USER, true, Instant.ofEpochSecond(99));

        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, OPTED_OUT_USER, "opted-out says hi"),
                EventSteps.untracked());
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage("200.1", null, ALLOWED_USER, "allowed says hi"),
                EventSteps.untracked());

        // The opted-out author's message is NOT persisted; the allowed author's IS.
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .as("opted-out author's message must be dropped by the person firewall")
                .isFalse();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "200.1"))
                .as("non-opted-out author's message must be stored")
                .isTrue();
    }

    @Test
    @DisplayName("opting back in re-allows a previously opted-out author's ingest")
    void personFirewall_optBackIn_reallowsIngest() {
        participantConsentRepositoryRows.decide(workspaceId, TEAM, OPTED_OUT_USER, true, Instant.now());
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, OPTED_OUT_USER, "while opted out"),
                EventSteps.untracked());
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();

        // Opt back in (ingestion_opted_out → false), then a fresh message from the same author is now stored.
        participantConsentRepositoryRows.decide(workspaceId, TEAM, OPTED_OUT_USER, false, Instant.now());
        String later = SlackTs.ofInstant(Instant.now().plusSeconds(1));
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage(later, null, OPTED_OUT_USER, "after opting back in"),
                EventSteps.untracked());
        // A later history read offers the message from before the choice again.
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage("100.1", null, OPTED_OUT_USER, "while opted out"),
                EventSteps.untracked());

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, later))
                .as("after opting back in, the author's ingest is allowed again")
                .isTrue();
        // The message sent while opted out stays absent, also after a history read.
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "100.1"))
                .isFalse();
    }

    @Test
    void shouldStillRefuseAnOptedOutAuthorWhenSlackWasDisconnected() {
        participantConsentRepositoryRows.decide(workspaceId, TEAM, OPTED_OUT_USER, true, Instant.now());
        participantConsentRepositoryRows.decide(workspaceId, TEAM, ALLOWED_USER, false, Instant.now());

        dataEraser.eraseWorkspace(workspaceId);

        assertThat(consentGate().ingestionAllowed(workspaceId, TEAM, OPTED_OUT_USER))
                .isFalse();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.participant_consent WHERE workspace_id=? AND slack_user_id=?",
                        Long.class,
                        workspaceId,
                        ALLOWED_USER))
                .isEqualTo(1);
    }

    @Test
    void permanentErasureControl_survivesConsentOptIn_andDoesNotSuppressAnotherTeamOrPerson() {
        UUID suppressionId = databaseTestUtils.erase(WorkFixtures.slackServer(workspaceId), OPTED_OUT_USER, TEAM);
        participantConsentRepositoryRows.decide(workspaceId, TEAM, OPTED_OUT_USER, false, Instant.now());

        // Sent after the opt-in, so only the erasure control can refuse it.
        String later = SlackTs.ofInstant(Instant.now().plusSeconds(1));
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage(later, null, OPTED_OUT_USER, "must stay absent"),
                EventSteps.untracked());
        ingestService.ingestChannelMessage(
                new Receiver(workspaceId, connectionId),
                TEAM,
                CHANNEL,
                new SlackIngestService.ChannelMessage("200.1", null, ALLOWED_USER, "unrelated person"),
                EventSteps.untracked());

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, later))
                .isFalse();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "200.1"))
                .isTrue();
        fixtureRows.update("UPDATE identity_restriction SET provider_team_id=? WHERE id=?", "T-OTHER", suppressionId);
        assertThat(consentGate().ingestionAllowed(workspaceId, TEAM, OPTED_OUT_USER))
                .isTrue();
    }
}
