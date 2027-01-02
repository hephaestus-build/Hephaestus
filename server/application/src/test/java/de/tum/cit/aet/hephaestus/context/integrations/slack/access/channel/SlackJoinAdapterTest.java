package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageTeam;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackRefusal;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class SlackJoinAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 42L;
    private static final String CHANNEL = "C1";
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Workspaces workspaces = WorkspaceSummaryFixtures.active(WORKSPACE);

    @Mock
    private SlackMessageService client;

    @Mock
    private SlackMonitoredChannelRepository channels;

    @Mock
    private SlackChannelConsentEventRepository events;

    @Mock
    private MessageTeams connections;

    private SlackJoinAdapter adapter;

    @BeforeEach
    void setUp() {
        var channel = new SlackMonitoredChannel();
        channel.setId(11L);
        channel.setWorkspaceId(WORKSPACE);
        channel.setSlackChannelId(CHANNEL);
        channel.setSlackTeamId("T1");
        lenient()
                .when(channels.findByWorkspaceIdAndSlackChannelId(WORKSPACE, CHANNEL))
                .thenReturn(Optional.of(channel));
        lenient().when(connections.findActive(WORKSPACE)).thenReturn(Optional.of(messageTeam("T1", null)));
        var beans = new StaticListableBeanFactory(Map.of("slack", client));
        adapter = new SlackJoinAdapter(
                beans.getBeanProvider(SlackMessageService.class), channels, events, connections, workspaces, mapper);
    }

    private ActionAttempt attempt(boolean started, boolean fence) {
        return new ActionAttempt(
                UUID.randomUUID(),
                WORKSPACE,
                SlackChannelJoinActions.KIND,
                "slack_join:42:11",
                "v0:key",
                mapper.valueToTree(new SlackChannelJoin(CHANNEL, "T1", 11L, 0L)),
                started ? 2 : 1,
                1L,
                started,
                false,
                null,
                proof -> fence && proof.getAsBoolean(),
                null);
    }

    private void membership(boolean joined) {
        when(client.lookupConversationDetailed(WORKSPACE, CHANNEL))
                .thenReturn(new SlackMessageService.ConversationLookup.Found(
                        new SlackMessageService.SlackConversationInfo(CHANNEL, "general", false, joined, false)));
    }

    @Test
    void shouldJoinOnlyAfterTheWriteFenceAccepts() {
        membership(false);
        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.Done(CHANNEL));
        verify(client).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    @Test
    void shouldRecoverAnUnknownJoinFromMembershipWithoutJoiningAgain() {
        membership(true);
        assertThat(adapter.execute(attempt(true, true))).isEqualTo(new ActionResult.Done(CHANNEL));
        verify(client, never()).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    @Test
    void shouldJoinAgainOnlyAfterReadbackProvesTheAppIsNotAMember() {
        membership(false);
        assertThat(adapter.execute(attempt(true, true))).isEqualTo(new ActionResult.Absent(Duration.ZERO, true));
        verify(client, never()).joinPublicChannel(WORKSPACE, CHANNEL);

        assertThat(adapter.execute(attempt(false, true)))
                .as("the attempt after the proof")
                .isEqualTo(new ActionResult.Done(CHANNEL));
        verify(client).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    @Test
    void shouldKeepUnreadableMembershipUncertain() {
        when(client.lookupConversationDetailed(WORKSPACE, CHANNEL))
                .thenReturn(new SlackMessageService.ConversationLookup.Unavailable("transport_failure"));
        assertThat(adapter.execute(attempt(true, true))).isInstanceOf(ActionResult.Reread.class);
        verify(client, never()).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    @Test
    void shouldCancelAJoinFromAReplacedConsentSetup() {
        when(events.findLatestSetupRevision(WORKSPACE, CHANNEL)).thenReturn(1L);
        assertThat(adapter.execute(attempt(false, true)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        verifyNoInteractions(client);
    }

    @Test
    void shouldStartAJoinOnlyForTheChannelSetupThatIsLockedAndCurrent() {
        var join = mapper.valueToTree(new SlackChannelJoin(CHANNEL, "T1", 11L, 0L));
        assertThat(adapter.sourceIsCurrent(WORKSPACE, join, false))
                .as("the channel row is gone")
                .isFalse();

        when(channels.findForUpdate(WORKSPACE, CHANNEL)).thenReturn(Optional.of(new SlackMonitoredChannel()));
        assertThat(adapter.sourceIsCurrent(WORKSPACE, join, false)).isTrue();

        when(events.findLatestSetupRevision(WORKSPACE, CHANNEL)).thenReturn(1L);
        assertThat(adapter.sourceIsCurrent(WORKSPACE, join, false))
                .as("the channel was set up again")
                .isFalse();
    }

    @Test
    void shouldNotClaimAbsenceAfterAnUnknownJoinOfAReplacedSetup() {
        when(events.findLatestSetupRevision(WORKSPACE, CHANNEL)).thenReturn(1L);
        assertThat(adapter.execute(attempt(true, true)))
                .isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verifyNoInteractions(client);
    }

    @Test
    void shouldRefuseToJoinAfterItsFenceWasLost() {
        membership(false);
        assertThat(adapter.execute(attempt(false, false))).isInstanceOf(ActionResult.Abandoned.class);
        verify(client, never()).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    @Test
    void shouldRecordRestoreHoldAsCancellation() {
        membership(false);
        doThrow(new SlackSendException(WORKSPACE, CHANNEL, "restore_hold"))
                .when(client)
                .joinPublicChannel(WORKSPACE, CHANNEL);
        assertThat(adapter.execute(attempt(false, true)))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.SILENCED));
    }

    /** Only an HTTP 429 names a wait. Slack also refuses for a time in the body of an HTTP 200 answer. */
    @ParameterizedTest
    @CsvSource({"ratelimited,120000,PT2M", "ratelimited,-1,PT1M", "rate_limited,-1,PT1M", "team_added_to_org,-1,PT1M"})
    void shouldJoinAfterTheWaitWhenSlackTakesNoJoinForNow(String code, long retryAfterMillis, Duration wait) {
        membership(false);
        doThrow(new SlackSendException(WORKSPACE, CHANNEL, code, retryAfterMillis))
                .doNothing()
                .when(client)
                .joinPublicChannel(WORKSPACE, CHANNEL);

        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.NotWritten(wait));
        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.Done(CHANNEL));
    }

    @Test
    void shouldRecordTheErrorWhenSlackRefusesTheJoinForGood() {
        membership(false);
        doThrow(new SlackSendException(WORKSPACE, CHANNEL, "missing_scope"))
                .when(client)
                .joinPublicChannel(WORKSPACE, CHANNEL);

        try (var logs = new LogCapture(SlackRefusal.class)) {
            assertThat(adapter.execute(attempt(false, true)))
                    .isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));
            assertThat(logs.events("slack.write.refused"))
                    .singleElement()
                    .satisfies(record -> assertThat(record)
                            .containsEntry("action.kind", "SLACK_JOIN")
                            .containsEntry("slack.error", "missing_scope"));
        }
    }

    private ActionCheck restoreCheck() {
        return new ActionCheck(
                UUID.randomUUID(),
                WORKSPACE,
                SlackChannelJoinActions.KIND,
                "slack_join:42:11",
                "slack_join:42:11",
                mapper.valueToTree(new SlackChannelJoin(CHANNEL, "T1", 11L, 0L)),
                null,
                null,
                Instant.EPOCH,
                false);
    }

    private void lookup(SlackMessageService.ConversationLookup answer) {
        when(client.lookupConversationDetailed(WORKSPACE, CHANNEL, ConnectionPurpose.RESTORE_READBACK))
                .thenReturn(answer);
    }

    private static SlackMessageService.ConversationLookup.Found channel(
            boolean privateChannel, boolean member, boolean archived) {
        return new SlackMessageService.ConversationLookup.Found(
                new SlackMessageService.SlackConversationInfo(CHANNEL, "general", privateChannel, member, archived));
    }

    @Test
    void shouldFindTheJoinDoneWhenARestoreCheckReadsTheAppAsAMember() {
        lookup(channel(false, true, false));
        assertThat(adapter.check(restoreCheck())).isEqualTo(new CheckResult.Found(CHANNEL));
        verify(client, never()).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    @ParameterizedTest
    @MethodSource("channelsWithoutTheApp")
    void shouldProveTheJoinAbsentWhenSlackAnswersWithoutTheAppAsAMember(SlackMessageService.ConversationLookup answer) {
        lookup(answer);
        assertThat(adapter.check(restoreCheck())).isEqualTo(new CheckResult.Absent());
        verify(client, never()).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    static Stream<SlackMessageService.ConversationLookup> channelsWithoutTheApp() {
        return Stream.of(
                channel(false, false, false),
                channel(false, false, true),
                channel(true, false, false),
                new SlackMessageService.ConversationLookup.NotFound("channel_not_found"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ratelimited", "transport_failure", "internal_error", "empty_response"})
    void shouldKeepTheBarrierWhenSlackCannotAnswerTheRestoreCheck(String error) {
        lookup(new SlackMessageService.ConversationLookup.Unavailable(error));
        assertThat(adapter.check(restoreCheck())).isEqualTo(new CheckResult.Unknown());
        verify(client, never()).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "no_active_slack_connection",
                "invalid_auth",
                "account_inactive",
                "token_revoked",
                "token_expired",
                "not_authed"
            })
    void shouldEndTheJoinUnprovenWhenNoCredentialCanReadTheChannel(String error) {
        lookup(new SlackMessageService.ConversationLookup.Unavailable(error));
        assertThat(adapter.check(restoreCheck())).isEqualTo(new CheckResult.Unprovable(SlackJoinAdapter.NO_CONNECTION));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "missing_scope",
                "team_access_not_granted",
                "not_allowed_token_type",
                "ekm_access_denied",
                "access_denied",
                "no_permission",
                "channel_is_limited_access",
                "enterprise_is_restricted",
                "accesslimited"
            })
    void shouldEndTheJoinUnprovenWhenTheAppLacksTheRightToReadTheChannel(String error) {
        lookup(new SlackMessageService.ConversationLookup.Unavailable(error));
        assertThat(adapter.check(restoreCheck())).isEqualTo(new CheckResult.Unprovable(SlackJoinAdapter.NO_PERMISSION));
        verify(client, never()).joinPublicChannel(WORKSPACE, CHANNEL);
    }

    @Test
    void shouldEndTheJoinUnprovenWhenTheCredentialCannotBeRead() {
        when(client.lookupConversationDetailed(WORKSPACE, CHANNEL, ConnectionPurpose.RESTORE_READBACK))
                .thenThrow(new MissingCredentialKeyException("key version 3 is not configured"))
                .thenThrow(new CredentialUnreadableException(7L, IntegrationKind.SLACK, new IllegalStateException()));
        assertThat(adapter.check(restoreCheck())).isEqualTo(new CheckResult.Unprovable(SlackJoinAdapter.NO_CONNECTION));
        assertThat(adapter.check(restoreCheck())).isEqualTo(new CheckResult.Unprovable(SlackJoinAdapter.NO_CONNECTION));
    }

    @Test
    void shouldEndTheJoinUnprovenWithoutAReadWhenItsSetupMoved() {
        when(events.findLatestSetupRevision(WORKSPACE, CHANNEL)).thenReturn(1L);
        assertThat(adapter.check(restoreCheck()))
                .isEqualTo(new CheckResult.Unprovable(ActionStopReason.WITHDRAWN.name()));
        verifyNoInteractions(client);
    }

    @Test
    void shouldEndTheJoinUnprovenWithoutAReadWhenItsChannelRowIsGoneOrRevoked() {
        var revoked = new SlackMonitoredChannel();
        revoked.setId(11L);
        revoked.setWorkspaceId(WORKSPACE);
        revoked.setSlackChannelId(CHANNEL);
        revoked.setSlackTeamId("T1");
        revoked.setConsentState(SlackMonitoredChannel.ConsentState.REVOKED);
        var replaced = new SlackMonitoredChannel();
        replaced.setId(12L);
        replaced.setWorkspaceId(WORKSPACE);
        replaced.setSlackChannelId(CHANNEL);
        replaced.setSlackTeamId("T1");
        when(channels.findByWorkspaceIdAndSlackChannelId(WORKSPACE, CHANNEL))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(revoked))
                .thenReturn(Optional.of(replaced));

        for (int i = 0; i < 3; i++) {
            assertThat(adapter.check(restoreCheck()))
                    .isEqualTo(new CheckResult.Unprovable(ActionStopReason.WITHDRAWN.name()));
        }
        verifyNoInteractions(client);
    }

    @Test
    void shouldEndTheJoinUnprovenWithoutAReadWhenTheWorkspaceHasNoSlackForItsTeam() {
        when(connections.findActive(WORKSPACE))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(messageTeam("T2", null)));
        assertThat(adapter.check(restoreCheck()))
                .isEqualTo(new CheckResult.Unprovable(ActionStopReason.WITHDRAWN.name()));
        assertThat(adapter.check(restoreCheck()))
                .isEqualTo(new CheckResult.Unprovable(ActionStopReason.WITHDRAWN.name()));
        verifyNoInteractions(client);
    }

    @Test
    void shouldEndTheJoinUnprovenWhenThisServerHasNoSlackClient() {
        var none = new StaticListableBeanFactory(Map.of());
        var withoutSlack = new SlackJoinAdapter(
                none.getBeanProvider(SlackMessageService.class), channels, events, connections, workspaces, mapper);
        assertThat(withoutSlack.check(restoreCheck()))
                .isEqualTo(new CheckResult.Unprovable(ActionStopReason.NOT_CONFIGURED.name()));
    }

    @Test
    void shouldReadMembershipAfterATransportFailure() {
        membership(false);
        doThrow(new SlackSendException(WORKSPACE, CHANNEL, "transport_failure"))
                .when(client)
                .joinPublicChannel(WORKSPACE, CHANNEL);
        assertThat(adapter.execute(attempt(false, true))).isInstanceOf(ActionResult.Reread.class);
    }

    @Test
    void shouldWaitWithTheJoinUntilTheWorkspaceResumes() {
        assertThat(adapter.whileInactive("join", attempt(false, true).payload()))
                .isEqualTo(InactiveWorkspace.WAITS);
    }

    @Test
    void shouldWaitWithTheJoinWhenTheWorkspaceStopsDuringTheAttempt() {
        membership(false);
        doAnswer(_ -> {
                    WorkspaceSummaryFixtures.suspend(workspaces, WORKSPACE);
                    throw new SlackSendException(WORKSPACE, CHANNEL, "no_active_slack_connection");
                })
                .when(client)
                .joinPublicChannel(WORKSPACE, CHANNEL);

        assertThat(adapter.execute(attempt(false, true))).isEqualTo(new ActionResult.NotWritten(Duration.ofMinutes(5)));
    }
}
