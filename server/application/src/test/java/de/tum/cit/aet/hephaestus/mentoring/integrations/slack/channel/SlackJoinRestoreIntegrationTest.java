package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.action.ActionRequest;
import de.tum.cit.aet.hephaestus.actions.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.actions.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.actions.action.RestoreScope;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The restore barrier over a live Slack channel join, against PostgreSQL: a join that Slack shows done ends, one that it
 * shows absent runs after the barrier lifts, and one that no credential can read ends unproven. The barrier is
 * instance-wide, so each test sets aside the live rows that earlier tests left, and lowers the barrier when it ends.
 */
class SlackJoinRestoreIntegrationTest extends BaseIntegrationTest {
    private static final AtomicLong TEAMS = new AtomicLong(System.nanoTime() % 1_000_000);
    private static final String CHANNEL = "CJOINRESTORE";

    @Autowired
    private AgentActions actions;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private MessageTeams slackConnections;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackChannelConsentEventRepository events;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ApplicationContext context;

    private final SlackMessageService slack = mock();
    private long workspace;
    private String team;
    private UUID join;

    @BeforeEach
    void joinPending() {
        team = "TJOIN" + TEAMS.incrementAndGet();
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("slack-join-restore-" + System.nanoTime()))
                .getId());
        var connection = new Connection(workspace, IntegrationKind.SLACK, new SlackConfig(team, "Slack", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspace);
        channel.setSlackTeamId(team);
        channel.setConnectionId(connection.getId());
        channel.setSlackChannelId(CHANNEL);
        channel.setChannelName("general");
        channel.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        long row = Objects.requireNonNull(channels.saveAndFlush(channel).getId());
        String key = "slack_join:" + workspace + ":" + row + ":1";
        join = actions.enqueue(new ActionRequest(
                SlackChannelJoinActions.KIND,
                workspace,
                SlackChannelJoinActions.lane(workspace, CHANNEL),
                key,
                key,
                context.getBean(ObjectMapper.class).valueToTree(new SlackChannelJoin(CHANNEL, team, row, 0L)),
                null,
                3,
                null,
                null,
                RestoreScope.NotNeeded.INSTANCE));
        ActionTestSupport.raiseBarrier(context);
        // Only this test's join stays pending.
        fixtureRows.update(
                "UPDATE agent_action SET restore_outcome = 'REPEATS', check_after = NULL"
                        + " WHERE restore_outcome = 'PENDING' AND id <> ?",
                join);
    }

    @AfterEach
    void lowerTheBarrier() {
        fixtureRows.update(
                "UPDATE agent_action SET restore_outcome = NULL, restore_barrier_at = NULL, check_after = NULL,"
                        + " check_leased_until = NULL, check_token = NULL WHERE ended_at IS NULL AND restore_outcome IS NOT NULL");
        fixtureRows.update("DELETE FROM restore_barrier");
    }

    @UnboundEntryPoint
    @Test
    void shouldEndAJoinThatSlackShowsDoneAndLiftTheBarrierWhenTheAppIsAMember() {
        lookup(new SlackMessageService.ConversationLookup.Found(
                new SlackMessageService.SlackConversationInfo(CHANNEL, "general", false, true, false)));

        restoreChecks().runDue();
        restoreChecks().runDue();

        assertThat(row())
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry("readback_ref", CHANNEL)
                .containsEntry("attempts", 0);
        assertThat(barrier.isUp()).isFalse();
        verify(slack, never()).joinPublicChannel(workspace, CHANNEL);
    }

    @UnboundEntryPoint
    @Test
    void shouldRunAJoinThatSlackShowsAbsentAfterTheBarrierLiftsWhenTheAppIsNoMember() {
        lookup(new SlackMessageService.ConversationLookup.Found(
                new SlackMessageService.SlackConversationInfo(CHANNEL, "general", false, false, false)));

        restoreChecks().runDue();
        restoreChecks().runDue();

        assertThat(row())
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "ABSENT")
                .containsEntry("attempts", 0);
        assertThat(barrier.isUp()).isFalse();
        verify(slack, never()).joinPublicChannel(workspace, CHANNEL);

        ActionTestSupport.due(jdbc, SlackChannelJoinActions.lane(workspace, CHANNEL));
        ActionTestSupport.runLane(
                ActionTestSupport.withAdapter(context, adapter()),
                jdbc,
                SlackChannelJoinActions.lane(workspace, CHANNEL));

        verify(slack).joinPublicChannel(workspace, CHANNEL);
        assertThat(row()).containsEntry("state", "DONE");
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({"token_revoked, " + SlackJoinAdapter.NO_CONNECTION, "missing_scope, " + SlackJoinAdapter.NO_PERMISSION})
    void shouldEndAJoinUnprovenAndLiftTheBarrierWhenOnlyAReconnectCanLetSlackBeRead(String error, String reason) {
        lookup(new SlackMessageService.ConversationLookup.Unavailable(error));

        restoreChecks().runDue();
        restoreChecks().runDue();

        assertThat(row())
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("restore_outcome", "UNPROVEN")
                .containsEntry("restore_reason", reason);
        assertThat(barrier.isUp()).isFalse();
        verify(slack, never()).joinPublicChannel(workspace, CHANNEL);
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheJoinPendingAndTheBarrierUpWhileSlackCannotBeRead() {
        lookup(new SlackMessageService.ConversationLookup.Unavailable("ratelimited"));

        restoreChecks().runDue();
        restoreChecks().runDue();

        assertThat(row())
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("attempts", 0)
                .containsEntry("checks", 1);
        assertThat(barrier.isUp()).isTrue();
    }

    private void lookup(SlackMessageService.ConversationLookup answer) {
        when(slack.lookupConversationDetailed(workspace, CHANNEL)).thenReturn(answer);
        when(slack.lookupConversationDetailed(workspace, CHANNEL, ConnectionPurpose.RESTORE_READBACK))
                .thenReturn(answer);
    }

    private Map<String, @Nullable Object> row() {
        return fixtureRows.queryForMap(
                "SELECT state, restore_outcome, restore_reason, readback_ref, attempts, checks FROM agent_action"
                        + " WHERE id = ?",
                join);
    }

    private RestoreChecks restoreChecks() {
        return ActionTestSupport.restoreChecksWith(context, adapter());
    }

    private SlackJoinAdapter adapter() {
        var beans = new StaticListableBeanFactory(Map.of("slack", slack));
        return new SlackJoinAdapter(
                beans.getBeanProvider(SlackMessageService.class),
                channels,
                events,
                slackConnections,
                context.getBean(Workspaces.class),
                context.getBean(ObjectMapper.class));
    }
}
