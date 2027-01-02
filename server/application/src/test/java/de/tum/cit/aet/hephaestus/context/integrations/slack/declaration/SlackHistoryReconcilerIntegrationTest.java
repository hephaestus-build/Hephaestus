package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import com.slack.api.model.Reaction;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelConsentService.SlackChannelActivatedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelMetadataRefresher;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelSyncRequest;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.ConversationLookup;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.HistoryPage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.MemberPage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.SlackConversationInfo;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackSyncWrites;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelContent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackChannelHistorySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackChannelMemberSync;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackHistoryReconciler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackHistoryTestSupport;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackSyncProperties;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.context.sync.SyncTestSchedules;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** The deletion check against real rows: what a lost deletion leaves behind, and what it must keep. */
class SlackHistoryReconcilerIntegrationTest extends BaseIntegrationTest {

    private static final String TEAM = "T1";
    private static final String OTHER_TEAM = "T2";
    private static final String CHANNEL = "C1";
    private static final Instant NOW = Instant.now();
    private static final Instant ANNOUNCED = NOW.minus(Duration.ofDays(170));
    private static final String DELETED = SlackTs.ofInstant(NOW.minus(Duration.ofDays(10)));
    private static final String KEPT =
            SlackTs.ofInstant(NOW.minus(Duration.ofDays(10)).plusSeconds(60));
    private static final String EDITED =
            SlackTs.ofInstant(NOW.minus(Duration.ofDays(10)).plusSeconds(120));
    private static final String BEYOND_VISIBLE_HISTORY =
            SlackTs.ofInstant(NOW.minus(Duration.ofDays(90).minusHours(1)));
    private static final String WATERMARK = SlackTs.ofInstant(NOW.minus(Duration.ofDays(1)));
    private static final String RETENTION_FLOOR = SlackTs.ofInstant(NOW.minus(Duration.ofDays(180)));

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private SlackThreadRepository threads;

    @Autowired
    private SlackThreadRemoval threadRemoval;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private Removals removals;

    @Autowired
    private SlackParticipantConsentRepository participantConsents;

    private SlackMessageRepository messagesRows;
    private SlackMonitoredChannelRepository channelsRows;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(FixtureSql fixtures, SlackMessageRepository messages, SlackMonitoredChannelRepository channels) {
        messagesRows = fixtures.asWorkspaceCaller(messages);
        channelsRows = fixtures.asWorkspaceCaller(channels);
    }

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    private ConversationContextLocks contextFence;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connectionRows;

    @Autowired
    private SlackSyncWrites writes;

    @Autowired
    private SlackChannelConsentService consentService;

    @Autowired
    private SyncConnections sources;

    @Autowired
    private SyncJobRepository jobs;

    @Autowired
    private SyncRunRepository runs;

    @Autowired
    private SyncRequests requests;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private MembershipRepository membershipRows;

    private final SlackRosterIdentityResolver identities = mock(SlackRosterIdentityResolver.class);
    private final MessageTeams teams = mock(MessageTeams.class);
    private SlackSync runner;
    private final SlackMessageService slack = mock(SlackMessageService.class);

    /** The channel's history as Slack holds it now; a read returns the messages of its range. */
    private final List<Message> history = new ArrayList<>();

    /** The same repositories for the test itself: an entry point under test starts without an organization. */
    private WorkspaceRepository workspaceRows;

    private SyncJobRepository jobRows;
    private AccountRepository accountRows;

    private SlackHistoryReconciler reconciler;
    private SlackMonitoredChannel channel;

    private long workspaceId;
    private MessageGrant connection;
    private long otherWorkspaceId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        workspaceRows = fixtureSql.asCaller(workspaces);
        jobRows = fixtureSql.asCaller(jobs);
        accountRows = fixtureSql.asCaller(accounts);
        workspaceId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("slack-reconcile"))
                .getId();
        otherWorkspaceId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("slack-reconcile-other"))
                .getId();
        channel = active(workspaceId, TEAM);
        connection = new MessageGrant(
                workspaceId, Objects.requireNonNull(channel.getConnectionId()), TEAM, 1L, ConnectionPurpose.WORK, null);
        when(slack.connection(workspaceId)).thenReturn(Optional.of(connection));
        when(teams.findUse(workspaceId))
                .thenReturn(messageUse(new WorkspaceConnectionRef(
                        IntegrationKind.SLACK, workspaceId, TEAM, connection.connectionId())));
        active(otherWorkspaceId, OTHER_TEAM);
        MessageHistory storedMessages = mock(MessageHistory.class);
        when(teams.findActive(workspaceId))
                .thenReturn(ConnectionFixtures.messageUse(new WorkspaceConnectionRef(
                                IntegrationKind.SLACK,
                                workspaceId,
                                TEAM,
                                Objects.requireNonNull(channel.getConnectionId())))
                        .allowed());
        when(storedMessages.findStored(workspaceId))
                .thenReturn(List.of(new StoredTeam(
                        workspaceId, Objects.requireNonNull(channel.getConnectionId()), TEAM, null, false)));
        var ingest = new SlackIngestService(
                storedMessages,
                workspaceLocks,
                channels,
                new SlackChannelConsentGate(teams, channels),
                new SlackParticipantConsentGate(participantConsents, providers, removals),
                messages,
                threads,
                identities,
                new SlackChannelErasure(
                        new SlackChannelLocks(workspaceLocks, channels),
                        mock(StoredEvents.class),
                        channels,
                        mock(SlackChannelConsentEventRepository.class),
                        new SlackChannelContent(
                                threads, threadRemoval, modules, messages, mock(SlackChannelMembers.class)),
                        contextFence,
                        mock(ConversationCopies.class),
                        event -> {},
                        (kind, refs) -> {}),
                true,
                new TransactionTemplate(transactionManager),
                (kind, refs) -> {});
        var properties = new SlackSyncProperties("-", 10, 15, Duration.ZERO, true, 5, false, 10);
        when(storedMessages.retentionDays(workspaceId)).thenReturn(OptionalInt.of(180));
        // The reconciler opens no transaction: each method of the store runs in its own, as it does for the bean.
        var transactions = new TransactionInterceptor();
        transactions.setTransactionManager(transactionManager);
        transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(ingest);
        proxy.addAdvice(transactions);
        var store = (SlackIngestService) proxy.getProxy();
        reconciler = new SlackHistoryReconciler(
                messages,
                writes,
                channels,
                slack,
                store,
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new ObjectMapper());
        var sync = new SlackChannelHistorySyncService(
                writes,
                channels,
                threads,
                slack,
                store,
                new SlackHistory(storedMessages, new Retention(24)),
                reconciler,
                properties,
                Clock.systemUTC());
        runner = new SlackSync(
                sync,
                mock(SlackChannelMetadataRefresher.class),
                mock(SlackChannelMemberSync.class),
                teams,
                channels,
                properties);
        when(slack.fetchHistoryPage(eq(connection), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenAnswer(read -> new HistoryPage(
                        history.stream()
                                .filter(m -> SlackTs.compare(m.getTs(), read.getArgument(2)) >= 0
                                        && SlackTs.compare(m.getTs(), read.getArgument(3)) <= 0)
                                .toList(),
                        null));

        store(workspaceId, TEAM, DELETED, "deleted during the outage");
        store(workspaceId, TEAM, KEPT, "still in Slack");
        store(otherWorkspaceId, OTHER_TEAM, DELETED, "another workspace");
        inSlack(KEPT);
    }

    private SlackMonitoredChannel active(long workspace, String team) {
        SlackMonitoredChannel monitored = new SlackMonitoredChannel();
        monitored.setWorkspaceId(workspace);
        monitored.setServerId(WorkFixtures.slackServer(workspace));
        monitored.setConnectionId(SlackThreadTestSupport.connect(connectionRows, workspace, team)
                .connection()
                .connectionId());
        monitored.setSlackTeamId(team);
        monitored.setSlackChannelId(CHANNEL);
        monitored.setConsentState(ConsentState.ACTIVE);
        monitored.setConsentAnnouncedAt(ANNOUNCED);
        monitored.setIngestAfter(ANNOUNCED);
        monitored.setLastHistorySyncedTs(WATERMARK);
        return channelsRows
                .findById(channelsRows.saveAndFlush(monitored).getId())
                .orElseThrow();
    }

    private Message inSlack(String ts) {
        Message message = new Message();
        message.setTs(ts);
        history.add(message);
        return message;
    }

    private void store(long workspace, String team, String ts, String text) {
        messagesRows.insertIfAbsent(workspace, team, CHANNEL, ts, null, null, null, text);
    }

    private SlackMessage stored(long workspace, String ts) {
        return messagesRows.findAll().stream()
                .filter(m -> m.getWorkspaceId() == workspace && m.getSlackTs().equals(ts))
                .findFirst()
                .orElseThrow();
    }

    private void reconcile() {
        SlackHistoryTestSupport.checkOlder(reconciler, connection, channel, RETENTION_FLOOR);
    }

    @Test
    void shouldEraseTheTextOfADeletedMessageAndKeepEverythingElse() {
        reconcile();

        var deleted = stored(workspaceId, DELETED);
        assertThat(deleted.getDeletedAt()).isNotNull();
        assertThat(deleted.getText()).isNull();
        assertThat(stored(workspaceId, KEPT).getText()).isEqualTo("still in Slack");
        assertThat(stored(workspaceId, KEPT).getDeletedAt()).isNull();
        assertThat(stored(otherWorkspaceId, DELETED).getText()).isEqualTo("another workspace");
        var checked = channelsRows.findById(channel.getId()).orElseThrow();
        assertThat(checked.getHistoryCheckedAt()).isNotNull();
        assertThat(checked.getHistoryCheckCursorTs()).isNull();
    }

    @Test
    void shouldKeepEveryMessageWhenTheReadFails() {
        when(slack.fetchHistoryPage(eq(connection), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenThrow(new SlackSendException(workspaceId, CHANNEL, "ratelimited"));

        reconcile();

        assertThat(stored(workspaceId, DELETED).getText()).isEqualTo("deleted during the outage");
        assertThat(stored(workspaceId, KEPT).getText()).isEqualTo("still in Slack");
        var deferred = channelsRows.findById(channel.getId()).orElseThrow();
        assertThat(deferred.getHistoryCheckedAt())
                .as("the failed channel goes behind the others")
                .isNotNull();
        assertThat(deferred.getHistoryCheckCursorTs())
                .as("the next turn retries the same day")
                .isNull();
    }

    @Test
    void shouldKeepAMessageOlderThanSlacksVisibleHistory() {
        store(workspaceId, TEAM, BEYOND_VISIBLE_HISTORY, "hidden by the free plan");

        reconcile();

        assertThat(stored(workspaceId, BEYOND_VISIBLE_HISTORY).getText()).isEqualTo("hidden by the free plan");
        assertThat(stored(workspaceId, DELETED).getText()).isNull();
    }

    @Test
    void shouldLeaveAMessageStoredInTheLastMinutesForALaterNight() {
        String justStored = SlackTs.ofInstant(NOW.minus(Duration.ofMinutes(5)));
        String settled = SlackTs.ofInstant(NOW.minus(Duration.ofMinutes(11)));
        store(workspaceId, TEAM, justStored, "posted a moment ago");
        store(workspaceId, TEAM, settled, "deleted a while ago");

        channel.setLastHistorySyncedTs(SlackTs.ofInstant(NOW));
        channel = channelsRows.saveAndFlush(channel);

        reconcile();

        assertThat(stored(workspaceId, justStored).getText()).isEqualTo("posted a moment ago");
        assertThat(stored(workspaceId, settled).getText()).isNull();
    }

    @Test
    void shouldApplyALostEditToAStoredMessage() {
        Message edited = history.getFirst();
        edited.setText("edited during the outage");
        var edit = new Message.Edited();
        edit.setTs(WATERMARK);
        edited.setEdited(edit);
        inSlack(DELETED);

        reconcile();

        assertThat(stored(workspaceId, KEPT).getText()).isEqualTo("edited during the outage");
        assertThat(stored(workspaceId, KEPT).getEditedAt()).isEqualTo(SlackTs.toInstant(WATERMARK));
        assertThat(stored(workspaceId, DELETED).getDeletedAt()).isNull();
    }

    /** The details belong to one version of the words, and the time of the edit names that version. */
    @Test
    void shouldStoreTheReactionsOfAnEditedMessage() {
        channel.setConsentAnnouncementId(UUID.randomUUID());
        channel = channelsRows.saveAndFlush(channel);
        messagesRows.insertIfAbsent(workspaceId, TEAM, CHANNEL, EDITED, null, "U1", null, "first words");
        var edit = new Message.Edited();
        edit.setTs(WATERMARK);
        var reaction = new Reaction();
        reaction.setName("eyes");
        reaction.setCount(3);
        var edited = new Message();
        edited.setTs(EDITED);
        edited.setUser("U1");
        edited.setText("edited words");
        edited.setEdited(edit);
        edited.setReactions(List.of(reaction));
        when(slack.fetchHistoryPage(eq(connection), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(edited), null, new SlackMessageDetails.Scopes(true, false)));

        reconcile();

        var stored = stored(workspaceId, EDITED);
        assertThat(stored.getEditedAt()).isEqualTo(SlackTs.toInstant(WATERMARK));
        assertThat(Objects.requireNonNull(stored.getCurrentDetails()).reactions())
                .containsExactly(Map.entry("eyes", 3));
    }

    @Autowired
    private OrganizationJobAspect organizationJobs;

    private final class Server {
        final SyncJobService service = new SyncJobService(jobs, runs, sources, requests, transactions);
        final SyncRuns queue = scheduled();

        private SyncRuns scheduled() {
            var target = new SyncRuns(
                    service,
                    runs,
                    jobs,
                    sources,
                    requests,
                    transactions,
                    new TaskExecutorAdapter(Runnable::run),
                    SyncTestSchedules.of(sources, Map.of(IntegrationKind.SLACK, runner)));
            var scheduled = new AspectJProxyFactory(target);
            scheduled.setProxyTargetClass(true);
            scheduled.addAspect(organizationJobs);
            return scheduled.getProxy();
        }

        final SlackChannelSyncRequest listener = new SlackChannelSyncRequest(teams, channels, queue);

        void activate(SlackMonitoredChannel added) {
            // The transaction that changed the channel ran in its organization.
            fixtureSql
                    .first()
                    .bind()
                    .run(() -> listener.onChannelConsentActivated(new SlackChannelActivatedEvent(
                            workspaceId, added.getSlackChannelId(), added.getId(), false)));
        }
    }

    private List<SyncJob> historyOfJobs() {
        return jobRows.findByConnectionIdAndWorkspaceId(connection.connectionId(), workspaceId, Pageable.unpaged())
                .getContent();
    }

    /** The scheduler asks it in the organization of the connection. */
    private boolean sourcesWait(Receiver receiver) {
        return fixtureSql.first().bind().call(() -> runner.sourcesWait(receiver));
    }

    private SyncJob onlyJob() {
        var historyRows = historyOfJobs();
        assertThat(historyRows).hasSize(1);
        return historyRows.getFirst();
    }

    private SlackMonitoredChannel addChannel(String team, String id) {
        var added = new SlackMonitoredChannel();
        added.setWorkspaceId(workspaceId);
        added.setServerId(WorkFixtures.slackServer(workspaceId));
        added.setSlackTeamId(team);
        if (team.equals(connection.teamId())) added.setConnectionId(connection.connectionId());
        added.setSlackChannelId(id);
        added.setConsentState(ConsentState.ACTIVE);
        added.setConsentAnnouncedAt(ANNOUNCED);
        added.setIngestAfter(ANNOUNCED);
        added.setLastHistorySyncedTs(WATERMARK);
        return channelsRows.saveAndFlush(added);
    }

    @Test
    void shouldStoreNoChannelMetadataWhenTheConnectionIsReplacedAfterTheLookup() {
        channel.setChannelName("original");
        channelsRows.saveAndFlush(channel);
        var properties = new SlackSyncProperties("-", 10, 15, Duration.ZERO, true, 5, true, 10);
        var metadata = new SlackChannelMetadataRefresher(writes, channels, slack, consentService);
        var historySync = mock(SlackChannelHistorySyncService.class);
        runner = new SlackSync(historySync, metadata, mock(SlackChannelMemberSync.class), teams, channels, properties);
        when(slack.lookupConversationDetailed(workspaceId, CHANNEL)).thenAnswer(call -> {
            var old = connectionRows.findById(connection.connectionId()).orElseThrow();
            ConnectionFixtures.reachState(old, ConnectionState.DISCONNECTED);
            connectionRows.saveAndFlush(old);
            var replacement = ConnectionFixtures.slack(workspaceId, new SlackConfig(OTHER_TEAM, "Slack", null));
            ConnectionFixtures.reachState(replacement, ConnectionState.ACTIVE);
            connectionRows.saveAndFlush(replacement);
            return new ConversationLookup.Found(new SlackConversationInfo(CHANNEL, "replacement", false, true, true));
        });

        new Server()
                .queue.request(
                        new SyncJobRequest(
                                workspaceId,
                                connection.connectionId(),
                                IntegrationKind.SLACK,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null),
                        null);

        verify(slack).lookupConversationDetailed(workspaceId, CHANNEL);
        var stored = channelsRows.findById(channel.getId()).orElseThrow();
        assertThat(stored.getChannelName()).isEqualTo("original");
        assertThat(stored.getConsentState()).isEqualTo(ConsentState.ACTIVE);
        assertThat(stored.getLastSyncError()).isNull();
        assertThat(stored.getHistorySyncedAt()).isNull();
        assertThat(stored.getHistoryCheckedAt()).isNull();
    }

    @Test
    void shouldRefuseThePreviousMonitoringPeriodWhenTheSameChannelIsActiveAgain() {
        var resumed = channelsRows.findById(channel.getId()).orElseThrow();
        resumed.setIngestAfter(ANNOUNCED.plusSeconds(1));
        channelsRows.saveAndFlush(resumed);

        assertThat(writes.stillActive(channel)).isFalse();
        assertThat(writes.stillActive(resumed)).isTrue();
    }

    @UnboundEntryPoint
    @Test
    void shouldContinueTheSameVisibleFirstReadAndSkipFinishedAndPausedChannels() {
        var first = new Server();
        channel.setIngestAfter(ANNOUNCED.minus(Duration.ofDays(1)));
        channel.setLastHistorySyncedTs(SlackTs.ofInstant(ANNOUNCED.minus(Duration.ofDays(1))));
        channelsRows.saveAndFlush(channel);
        when(slack.fetchMemberPage(eq(connection), eq(CHANNEL), any(), anyInt()))
                .thenReturn(new MemberPage(List.of("U1"), null));
        var second = addChannel(TEAM, "C2");
        addChannel(TEAM, "C3");
        when(slack.fetchHistoryPage(eq(connection), eq("C2"), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"))
                .thenAnswer(call -> {
                    first.service.stop();
                    return new HistoryPage(List.of(), null);
                });
        when(slack.fetchHistoryPage(eq(connection), eq("C3"), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));
        first.activate(channel);
        var waiting = onlyJob();
        assertThat(waiting.getTrigger()).isEqualTo(SyncJobTrigger.SYSTEM);
        assertThat(waiting.getStatus()).isEqualTo(SyncJobStatus.PENDING);
        assertThat(waiting.getStartedAt()).isNotNull();
        second.setConsentState(ConsentState.PAUSED);
        channelsRows.saveAndFlush(second);

        var next = new Server();
        var workspace = workspaceRows.findById(workspaceId).orElseThrow();
        workspace.suspend();
        workspace = workspaceRows.saveAndFlush(workspace);
        next.queue.tick();
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.PENDING);
        workspace.resume();
        workspaceRows.saveAndFlush(workspace);
        next.queue.tick();

        var ended = onlyJob();
        assertThat(ended.getId()).isEqualTo(waiting.getId());
        assertThat(ended.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        verify(slack, times(1))
                .fetchHistoryPage(eq(connection), eq(CHANNEL), anyString(), anyString(), any(), anyInt());
        verify(slack).fetchMemberPage(eq(connection), eq(CHANNEL), any(), anyInt());
        verify(slack, times(2)).fetchHistoryPage(eq(connection), eq("C2"), anyString(), anyString(), any(), anyInt());
        verify(slack).fetchHistoryPage(eq(connection), eq("C3"), anyString(), anyString(), any(), anyInt());
        assertThat(sourcesWait(new Receiver(workspaceId, connection.connectionId())))
                .isFalse();
    }

    private void stopDuringPage(Server first, String id, String oldest, HistoryPage retry) {
        when(slack.fetchHistoryPage(eq(connection), eq(id), eq(oldest), anyString(), any(), anyInt()))
                .thenAnswer(call -> {
                    first.service.stop();
                    throw new SlackSendException(workspaceId, id, "ratelimited");
                })
                .thenReturn(retry);
    }

    private SyncJob resumePage(String id, String oldest, SyncJobStatus status) {
        var waiting = onlyJob();
        assertThat(waiting.getStatus()).isEqualTo(SyncJobStatus.PENDING);
        new Server().queue.tick();
        var ended = onlyJob();
        assertThat(ended.getId()).isEqualTo(waiting.getId());
        assertThat(ended.getStatus()).isEqualTo(status);
        verify(slack, times(2)).fetchHistoryPage(eq(connection), eq(id), eq(oldest), anyString(), any(), anyInt());
        return ended;
    }

    @UnboundEntryPoint
    @Test
    void shouldRetryTheFirstReadWhenTheFetchThrowsDuringShutdown() {
        var first = new Server();
        stopDuringPage(first, CHANNEL, WATERMARK, new HistoryPage(List.of(), null));
        first.activate(channel);

        var waiting = channelsRows.findById(channel.getId()).orElseThrow();
        assertThat(waiting.getConsentState()).isEqualTo(ConsentState.ACTIVE);
        assertThat(waiting.getHistorySyncedAt()).isNull();
        assertThat(waiting.getLastSyncError()).isNull();
        resumePage(CHANNEL, WATERMARK, SyncJobStatus.SUCCEEDED);
        assertThat(channelsRows.findById(channel.getId()).orElseThrow().getHistorySyncedAt())
                .isNotNull();
    }

    @UnboundEntryPoint
    @Test
    void shouldRetryTheDeletionCheckWhenTheFetchThrowsDuringShutdown() {
        var first = new Server();
        stopDuringPage(first, CHANNEL, DELETED, new HistoryPage(history, null));
        fixtureSql
                .asCaller(first.queue)
                .request(
                        new SyncJobRequest(
                                workspaceId,
                                connection.connectionId(),
                                IntegrationKind.SLACK,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.SCHEDULED,
                                null),
                        null);

        var waiting = channelsRows.findById(channel.getId()).orElseThrow();
        assertThat(waiting.getConsentState()).isEqualTo(ConsentState.ACTIVE);
        assertThat(waiting.getHistoryCheckedAt()).isNull();
        assertThat(waiting.getLastSyncError()).isNull();
        resumePage(CHANNEL, DELETED, SyncJobStatus.SUCCEEDED);
        assertThat(channelsRows.findById(channel.getId()).orElseThrow().getHistoryCheckedAt())
                .isNotNull();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheFailureCountWhenTheFirstReadResumesOnAnotherChannel() {
        var first = new Server();
        addChannel(TEAM, "C2");
        when(slack.fetchHistoryPage(eq(connection), eq(CHANNEL), eq(WATERMARK), anyString(), any(), anyInt()))
                .thenThrow(new SlackSendException(workspaceId, CHANNEL, "ratelimited"));
        stopDuringPage(first, "C2", WATERMARK, new HistoryPage(List.of(), null));
        first.activate(channel);

        var error = channelsRows.findById(channel.getId()).orElseThrow().getLastSyncError();
        assertThat(error).isEqualTo("History sync failed (ratelimited)");
        var ended = resumePage("C2", WATERMARK, SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(ended.getProgress()).containsEntry("currentStep", "Synced 1 of 2 channels · 1 skipped · 1 failed");
        assertThat(channelsRows.findById(channel.getId()).orElseThrow().getLastSyncError())
                .isEqualTo(error);
        verify(slack).fetchHistoryPage(eq(connection), eq(CHANNEL), anyString(), anyString(), any(), anyInt());
    }

    private void pauseOnFailedRead(String oldest) {
        addChannel(TEAM, "C2");
        when(slack.fetchHistoryPage(eq(connection), eq(CHANNEL), eq(oldest), anyString(), any(), anyInt()))
                .thenAnswer(call -> {
                    var current = channelsRows.findById(channel.getId()).orElseThrow();
                    current.setConsentState(ConsentState.PAUSED);
                    channelsRows.saveAndFlush(current);
                    throw new SlackSendException(workspaceId, CHANNEL, "is_archived");
                });
        when(slack.fetchHistoryPage(eq(connection), eq("C2"), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));
    }

    private void assertPausedWithoutError() {
        var paused = channelsRows.findById(channel.getId()).orElseThrow();
        assertThat(paused.getConsentState()).isEqualTo(ConsentState.PAUSED);
        assertThat(paused.getLastSyncError()).isNull();
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
    }

    @UnboundEntryPoint
    @Test
    void shouldContinueTheFirstReadWhenTheFailedChannelWasPausedBeforeTheErrorWrite() {
        pauseOnFailedRead(WATERMARK);

        new Server().activate(channel);

        assertPausedWithoutError();
        verify(slack).fetchHistoryPage(eq(connection), eq("C2"), eq(WATERMARK), anyString(), any(), anyInt());
    }

    @Test
    void shouldContinueTheDeletionCheckWhenTheFailedChannelWasPausedBeforeTheErrorWrite() {
        pauseOnFailedRead(DELETED);
        messagesRows.insertIfAbsent(workspaceId, TEAM, "C2", DELETED, null, null, null, "older message");

        new Server()
                .queue.request(
                        new SyncJobRequest(
                                workspaceId,
                                connection.connectionId(),
                                IntegrationKind.SLACK,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.SCHEDULED,
                                null),
                        null);

        assertPausedWithoutError();
        verify(slack).fetchHistoryPage(eq(connection), eq("C2"), eq(DELETED), eq(DELETED), any(), anyInt());
    }

    @UnboundEntryPoint
    @Test
    void shouldStopTheFirstReadWhenAnAdminCancelsDuringAPage() {
        var server = new Server();
        when(slack.fetchHistoryPage(eq(connection), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenAnswer(call -> {
                    server.service.requestCancel(
                            workspaceId, Objects.requireNonNull(onlyJob().getId()));
                    return new HistoryPage(List.of(), "next");
                });
        server.activate(channel);
        new Server().queue.tick();

        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        verify(slack).fetchHistoryPage(eq(connection), eq(CHANNEL), anyString(), anyString(), any(), anyInt());
        assertThat(channelsRows.findById(channel.getId()).orElseThrow().getHistorySyncedAt())
                .isNull();
    }

    @UnboundEntryPoint
    @Test
    void shouldReadAChannelAddedDuringAJobRightAfterIt() {
        var server = new Server();
        when(slack.fetchHistoryPage(eq(connection), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenAnswer(call -> {
                    var added = addChannel(TEAM, "C2");
                    server.activate(added);
                    return new HistoryPage(List.of(), null);
                });
        when(slack.fetchHistoryPage(eq(connection), eq("C2"), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));
        server.activate(channel);

        assertThat(historyOfJobs())
                .extracting(SyncJob::getStatus)
                .containsExactly(SyncJobStatus.SUCCEEDED, SyncJobStatus.SUCCEEDED);
        verify(slack).fetchHistoryPage(eq(connection), eq("C2"), anyString(), anyString(), any(), anyInt());
    }

    @UnboundEntryPoint
    @Test
    void shouldStopRequestingFirstReadsWhenTheHistoryWindowHasNotOpened() {
        channel.setLastHistorySyncedTs(SlackTs.ofInstant(Instant.now().plus(Duration.ofDays(1))));
        channelsRows.saveAndFlush(channel);

        new Server().queue.tick();

        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(channelsRows.findById(channel.getId()).orElseThrow().getLastSyncError())
                .isNotBlank();
        assertThat(sourcesWait(new Receiver(workspaceId, connection.connectionId())))
                .isFalse();
    }

    @UnboundEntryPoint
    @Test
    void shouldFindOnlyUnreadChannelsOfTheConnectedTeamAfterAMissedEvent() {
        var workspace = workspaceRows.findById(workspaceId).orElseThrow();
        workspace.suspend();
        workspace = workspaceRows.saveAndFlush(workspace);
        new Server().activate(channel);
        assertThat(historyOfJobs()).isEmpty();
        workspace.resume();
        workspaceRows.saveAndFlush(workspace);

        addChannel(OTHER_TEAM, "C2");
        var failed = addChannel(TEAM, "C3");
        channelsRows.recordHistorySyncError(workspaceId, failed.getSlackChannelId(), "Failed");
        assertThat(sourcesWait(new Receiver(workspaceId, connection.connectionId())))
                .isTrue();

        new Server().queue.tick();

        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(sourcesWait(new Receiver(workspaceId, connection.connectionId())))
                .isFalse();
        verify(slack, never()).fetchHistoryPage(eq(connection), eq("C2"), anyString(), anyString(), any(), anyInt());
        verify(slack, never()).fetchHistoryPage(eq(connection), eq("C3"), anyString(), anyString(), any(), anyInt());
    }

    @UnboundEntryPoint
    @Test
    void shouldRollBackMembershipAndMessageWhenAnotherServerTakesTheJobDuringAdmission() {
        var first = new Server();
        var workspace = workspaceRows.findById(workspaceId).orElseThrow();
        long accountId = Objects.requireNonNull(
                accountRows.save(new Account("Slack author")).getId());
        String ts = SlackTs.ofInstant(Instant.now().minusSeconds(120));
        Message message = inSlack(ts);
        message.setUser("U1");
        message.setText("A message");
        when(identities.displayName(workspaceId, TEAM, "U1")).thenReturn(Optional.of("Slack author"));
        when(identities.humanAccountId(workspaceId, TEAM, "U1", "Slack author")).thenAnswer(call -> {
            memberships.createMembership(workspace, accountId, Membership.WorkspaceRole.MEMBER);
            var other = new TransactionTemplate(transactionManager);
            other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            other.executeWithoutResult(status -> {
                long id = Objects.requireNonNull(onlyJob().getId());
                jdbc.update("UPDATE sync_job SET heartbeat_at = now() - interval '4 minutes' WHERE id = ?", id);
                assertThat(runs.takeFromLostServer(id, "Stopped", workspaceId)).contains(id);
            });
            first.service.stop();
            return Optional.of(accountId);
        });

        first.activate(channel);

        verify(identities).humanAccountId(workspaceId, TEAM, "U1", "Slack author");
        assertThat(onlyJob().getStatus()).isEqualTo(SyncJobStatus.PENDING);
        assertThat(onlyJob().getLost()).isOne();
        assertThat(fixtureSql
                        .asCaller(membershipRows)
                        .existsByWorkspace_IdAndId_AccountIdAndLeftAtIsNull(workspaceId, accountId))
                .isFalse();
        assertThat(fixtureSql
                        .asCaller(messages)
                        .existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, ts))
                .isFalse();
        var after = channelsRows.findById(channel.getId()).orElseThrow();
        assertThat(after.getLastHistorySyncedTs()).isEqualTo(WATERMARK);
        assertThat(after.getLastSyncError()).isNull();
        assertThat(after.getHistorySyncedAt()).isNull();
    }
}
