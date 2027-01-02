package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.PauseReason;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * An admin's removal of a Slack channel, a purge of the workspace, the end of the Slack connection, Slack's own events of
 * the channel, and the end of the channel's consent announcement. Each pair meets with the first one stopped while it
 * holds some of its rows, so two that took the rows in opposite orders would stop each other.
 */
class SlackChannelRemovalLockOrderIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String CHANNEL = "C1";

    /** The fence of the workspace's contexts, which an erasure of a channel takes after the channel. */
    private static final String FENCE = "pg_advisory_xact_lock(";

    private SlackChannelConsentService consent;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private WorkspaceRepository workspaces;

    private SlackMonitoredChannelRepository channels;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures, SlackMonitoredChannelRepository channels, SlackChannelConsentService consent) {
        this.channels = fixtures.asWorkspaceCaller(channels);
        this.consent = fixtures.asWorkspaceCaller(consent);
    }

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ProviderEventStore events;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private Workspace workspace;
    private long workspaceId;
    private long owner;

    @BeforeEach
    void setUp() {
        workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                "slack-removal-" + UUID.randomUUID().toString().substring(0, 8)));
        workspaceId = Objects.requireNonNull(workspace.getId());
        owner = Objects.requireNonNull(ensureOwnerMembership(workspace).getAccountId());
    }

    /** The purge has deleted the stored events when the admin removes the channel. */
    @Test
    void shouldFinishAPurgeAndLetTheRemovalOfAChannelWaitForIt() {
        activeChannel(CHANNEL);
        StoredEventHandling.stored(events, jdbc, workspaceId, "slack.T1." + CHANNEL + ".message");

        var met = meetings.meet(
                Tx.stopping(this::purge, "DELETE FROM provider_event WHERE workspace_id"),
                Tx.running(() -> catchThrowable(this::remove)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second())
                .as("the purge came first, so the removal finds no channel")
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(workspaces.findById(workspaceId))
                .get()
                .extracting(Workspace::getStatus)
                .isEqualTo(Workspace.WorkspaceStatus.PURGED);
        assertThat(channels.countByWorkspaceId(workspaceId)).isZero();
        assertThat(storedEvents()).isZero();
    }

    /** The admin's removal holds the channel and has not deleted its events when the purge starts. */
    @Test
    void shouldFinishTheRemovalOfAChannelAndLetAPurgeWaitForIt() {
        activeChannel(CHANNEL);
        StoredEventHandling.stored(events, jdbc, workspaceId, "slack.T1." + CHANNEL + ".message");

        var met = meetings.meet(Tx.stopping(this::remove, FENCE), Tx.running(this::purge));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(ConsentState.REVOKED);
        assertThat(met.second()).isTrue();
        assertThat(channels.countByWorkspaceId(workspaceId)).isZero();
        assertThat(storedEvents()).isZero();
    }

    enum Erasure {
        PURGE,
        SLACK_ROWS,
        REMOVAL
    }

    /** The end of the announcement holds the channel before its action, and each erasure cancels or deletes actions last. */
    @ParameterizedTest
    @EnumSource
    void shouldNotStopTheEndOfAConsentAnnouncement(Erasure erasure) {
        var announcement = new AtomicReference<ActionAttempt>();
        meetings.meetInBothOrders(
                () -> announcement.set(announced()),
                Tx.stopping(
                        () -> {
                            ActionTestSupport.record(
                                    context,
                                    announcement.get(),
                                    new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE));
                            return true;
                        },
                        // With the blank: slack.channel_consent_event starts with the same letters.
                        "slack.channel "),
                Tx.stopping(
                        () -> switch (erasure) {
                            case PURGE -> purge();
                            case SLACK_ROWS ->
                                inWorkspace(() -> {
                                    context.getBean(SlackDataEraser.class).eraseWorkspace(workspaceId);
                                    return true;
                                });
                            case REMOVAL -> remove();
                        },
                        FENCE));

        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND ended_at IS NULL",
                        Long.class,
                        workspaceId))
                .isZero();
    }

    private boolean purge() {
        return inWorkspace(
                () -> lifecycle.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null), owner));
    }

    private ConsentState remove() {
        return inWorkspace(() -> consent.transition(workspaceId, CHANNEL, ConsentState.REVOKED, null)
                .getConsentState());
    }

    /** Both requests come in their workspace. */
    private <T> T inWorkspace(Supplier<T> request) {
        return OrganizationJobs.workspace(workspaceId).call(request::get);
    }

    /** A new workspace whose channel waits for its announcement, with the attempt that carries the announcement out. */
    private ActionAttempt announced() {
        setUp();
        // One Slack team has one active connection, and a test can announce in two workspaces.
        String team = "T" + workspaceId;
        var connection = ConnectionFixtures.slack(workspaceId, new SlackConfig(team, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setServerId(WorkFixtures.slackServer(workspaceId));
        channel.setSlackChannelId(CHANNEL);
        channel.setConnectionId(connection.getId());
        channel.setSlackTeamId(team);
        channel.setConsentState(ConsentState.FAILED);
        channels.saveAndFlush(channel);
        consent.transition(workspaceId, CHANNEL, ConsentState.ACTIVE, null);
        return ActionTestSupport.claimLane(jdbc, mapper, SlackChannelJoinActions.lane(workspaceId, CHANNEL), context)
                .orElseThrow();
    }

    enum SlackReport {
        DELETED("channel_deleted") {
            @Override
            void handle(SlackChannelConsentService consent, long workspaceId, EventSteps attempt) {
                consent.revokeForPlatformEvent(
                        workspaceId, CHANNEL, Instant.now(), "channel deleted in Slack", attempt);
            }
        },
        ARCHIVED("channel_archive") {
            @Override
            void handle(SlackChannelConsentService consent, long workspaceId, EventSteps attempt) {
                consent.pauseForPlatformEvent(
                        workspaceId, CHANNEL, Instant.now(), PauseReason.ARCHIVED, "channel archived", attempt);
            }
        },
        RENAMED("channel_rename") {
            @Override
            void handle(SlackChannelConsentService consent, long workspaceId, EventSteps attempt) {
                consent.renameChannel(workspaceId, CHANNEL, "new-name", attempt);
            }
        };

        private final String type;

        SlackReport(String type) {
            this.type = type;
        }

        abstract void handle(SlackChannelConsentService consent, long workspaceId, EventSteps attempt);
    }

    /** The admin's removal holds the channel and has not deleted its events when Slack's own event of the channel comes. */
    @ParameterizedTest
    @EnumSource
    void shouldFinishARemovalAndLetTheChannelsOwnEventWaitForIt(SlackReport report) {
        activeChannel(CHANNEL);
        long event = StoredEventHandling.leased(events, jdbc, workspaceId, "slack.T1." + CHANNEL + "." + report.type);

        var met = meetings.meet(
                Tx.stopping(this::remove, FENCE),
                Tx.running(() -> catchThrowable(() -> StoredEventHandling.dispatch(
                        inbox, event, 1, Instant.now(), attempt -> report.handle(consent, workspaceId, attempt)))));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(ConsentState.REVOKED);
        assertThat(met.second())
                .as("the removal erased the event with the channel's other events")
                .hasMessage("erased-during-processing");
        assertThat(storedEvents()).isZero();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.channel_consent_event WHERE workspace_id = ? AND to_state = 'REVOKED'",
                        Long.class,
                        workspaceId))
                .isEqualTo(1);
    }

    private SlackMonitoredChannel activeChannel(String channelId) {
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setServerId(WorkFixtures.slackServer(workspaceId));
        channel.setSlackTeamId("T1");
        channel.setSlackChannelId(channelId);
        channel.setConsentState(ConsentState.ACTIVE);
        return channels.saveAndFlush(channel);
    }

    private Long storedEvents() {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Long.class, workspaceId));
    }
}
