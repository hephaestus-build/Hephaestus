package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.ConversationLookup;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.SlackConversationInfo;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.PauseReason;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackSyncWrites;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/**
 * The refresher's core safety rule: only DEFINITIVE Slack answers (archived, not-a-member, channel_not_found) may
 * pause an ACTIVE channel — a transport failure must never transition consent state.
 */
@Tag("unit")
class SlackChannelMetadataRefresherTest extends BaseUnitTest {

    private static final long WS = 42L;
    private static final String CHANNEL = "C1";

    private static final WorkspaceConnectionRef REF = new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T1", 17L);

    @Mock
    private SlackSyncWrites writes;

    @Mock
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Mock
    private SlackMessageService slackMessageService;

    @Mock
    private SlackChannelConsentService consentService;

    private SlackChannelMetadataRefresher refresher;

    @BeforeEach
    void setUp() {
        lenient().when(writes.stillActive(any())).thenReturn(true);
        lenient()
                .doAnswer(call -> {
                    call.getArgument(1, Runnable.class).run();
                    return null;
                })
                .when(writes)
                .write(any(), any());
        refresher = new SlackChannelMetadataRefresher(
                writes, monitoredChannelRepository, slackMessageService, consentService);
    }

    private SlackMonitoredChannel channel(ConsentState state, String name) {
        SlackMonitoredChannel c = new SlackMonitoredChannel();
        c.setWorkspaceId(WS);
        c.setSlackTeamId("T1");
        c.setConnectionId(REF.connectionId());
        c.setSlackChannelId(CHANNEL);
        c.setChannelName(name);
        c.setConsentState(state);
        return c;
    }

    private void stub(SlackMonitoredChannel channel, ConversationLookup lookup) {
        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(channel));
        when(slackMessageService.lookupConversationDetailed(WS, CHANNEL)).thenReturn(lookup);
    }

    private static ConversationLookup.Found found(String name, boolean member, boolean archived) {
        return new ConversationLookup.Found(new SlackConversationInfo(CHANNEL, name, false, member, archived));
    }

    @Test
    void shouldStopTheMetadataPassWhenTheJobIsLostBeforeTheWrite() {
        var channel = channel(ConsentState.ACTIVE, "original");
        stub(channel, found("new-name", true, false));
        var lost = mock(SyncRunLostException.class);
        doThrow(lost).when(writes).write(eq(channel), any());

        assertThatThrownBy(() -> refresher.refreshWorkspace(REF, null, () -> false))
                .isSameAs(lost);
        verify(consentService, never()).renameChannel(anyLong(), any(), any(), any());
    }

    @Test
    void healthyChannel_healsAStaleName_only() {
        stub(channel(ConsentState.ACTIVE, "old-name"), found("new-name", true, false));

        refresher.refreshWorkspace(REF, null, () -> false);

        verify(consentService).renameChannel(eq(WS), eq(CHANNEL), eq("new-name"), any());
        verify(consentService, never()).pauseForPlatformEvent(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void archivedChannel_pausesActive() {
        stub(channel(ConsentState.ACTIVE, "general"), found("general", true, true));

        refresher.refreshWorkspace(REF, null, () -> false);

        verify(consentService)
                .pauseForPlatformEvent(
                        eq(WS),
                        eq(CHANNEL),
                        any(Instant.class),
                        eq(PauseReason.ARCHIVED),
                        eq("The sync found that the channel is archived."),
                        any());
    }

    @Test
    void botNoLongerMember_pausesActive() {
        stub(channel(ConsentState.ACTIVE, "general"), found("general", false, false));

        refresher.refreshWorkspace(REF, null, () -> false);

        verify(consentService)
                .pauseForPlatformEvent(
                        eq(WS),
                        eq(CHANNEL),
                        any(Instant.class),
                        eq(PauseReason.APP_REMOVED),
                        eq("The sync found that the bot was removed from the channel."),
                        any());
    }

    @Test
    void channelNotFound_pausesActive() {
        stub(channel(ConsentState.ACTIVE, "general"), new ConversationLookup.NotFound("channel_not_found"));

        refresher.refreshWorkspace(REF, null, () -> false);

        verify(consentService)
                .pauseForPlatformEvent(
                        eq(WS),
                        eq(CHANNEL),
                        any(Instant.class),
                        eq(PauseReason.NOT_FOUND),
                        eq("The sync found that the channel no longer exists."),
                        any());
    }

    @Test
    void transportFailure_neverTransitionsConsent() {
        stub(channel(ConsentState.ACTIVE, "general"), new ConversationLookup.Unavailable("transport_failure"));

        refresher.refreshWorkspace(REF, null, () -> false);

        verify(consentService, never()).pauseForPlatformEvent(anyLong(), any(), any(), any(), any(), any());
        verify(consentService, never()).renameChannel(anyLong(), any(), any(), any());
    }

    @Test
    void shouldRenameAPausedChannelWithoutPausingItAgain() {
        var paused = channel(ConsentState.PAUSED, "old-name");
        stub(paused, found("new-name", true, true));

        refresher.refreshWorkspace(REF, null, () -> false);

        verify(writes, never()).stillActive(paused);
        verify(consentService).renameChannel(eq(WS), eq(CHANNEL), eq("new-name"), any());
        verify(consentService, never()).pauseForPlatformEvent(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldNotAskAReplacementConnectionAboutAnEarlierChannel() {
        var listed = channel(ConsentState.ACTIVE, "general");
        listed.setConnectionId(16L);
        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(listed));

        assertThat(refresher.refreshWorkspace(REF, null, () -> false)).isZero();
        verify(slackMessageService, never()).lookupConversationDetailed(anyLong(), any());
    }

    @Test
    void shouldNotReadMetadataWhenConsentEndedAfterTheListing() {
        var listed = channel(ConsentState.ACTIVE, "general");
        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(listed));
        when(writes.stillActive(listed)).thenReturn(false);

        refresher.refreshWorkspace(REF, null, () -> false);
        verify(slackMessageService, never()).lookupConversationDetailed(anyLong(), any());

        verify(consentService, never()).pauseForPlatformEvent(anyLong(), any(), any(), any(), any(), any());
    }

    /**
     * Cancellation must be honoured per channel, not per pass: each channel is its own
     * {@code conversations.info} round trip, so a refresher that only checked once would keep calling Slack
     * for a workspace with hundreds of allow-listed channels long after the admin pressed Cancel.
     */
    @Test
    void cancellationRequestedUpFront_callsSlackForNoChannelAtAll() {
        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(namedChannel("C1"), namedChannel("C2"), namedChannel("C3")));

        int checked = refresher.refreshWorkspace(REF, null, () -> true);

        assertThat(checked).isZero();
        verify(slackMessageService, never()).lookupConversationDetailed(anyLong(), any());
    }

    /** Mid-pass cancellation stops at the next channel boundary rather than draining the workspace. */
    @Test
    void cancellationRequestedAfterTheFirstChannel_stopsAtTheNextBoundary() {
        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(namedChannel("C1"), namedChannel("C2"), namedChannel("C3")));
        when(slackMessageService.lookupConversationDetailed(eq(WS), anyString()))
                .thenReturn(new ConversationLookup.Unavailable("transport_failure"));
        AtomicInteger polls = new AtomicInteger();

        int checked = refresher.refreshWorkspace(REF, null, () -> polls.getAndIncrement() > 0);

        assertThat(checked).isEqualTo(1);
        verify(slackMessageService, times(1)).lookupConversationDetailed(anyLong(), any());
    }

    @Test
    void shouldNotUseTheActiveTeamsTokenToLookUpAnotherTeamsChannel() {
        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(namedChannel("C1")));
        assertThat(refresher.refreshWorkspace(
                        new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T2", 17L), null, () -> false))
                .isZero();
        verify(slackMessageService, never()).lookupConversationDetailed(anyLong(), any());
    }

    @Test
    void withoutACancelSignal_everyChannelIsChecked() {
        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(namedChannel("C1"), namedChannel("C2")));
        when(slackMessageService.lookupConversationDetailed(eq(WS), anyString()))
                .thenReturn(new ConversationLookup.Unavailable("transport_failure"));

        assertThat(refresher.refreshWorkspace(REF, null, () -> false)).isEqualTo(2);
        verify(slackMessageService, times(2)).lookupConversationDetailed(anyLong(), any());
    }

    private SlackMonitoredChannel namedChannel(String channelId) {
        SlackMonitoredChannel c = channel(ConsentState.ACTIVE, "general");
        c.setSlackChannelId(channelId);
        return c;
    }
}
