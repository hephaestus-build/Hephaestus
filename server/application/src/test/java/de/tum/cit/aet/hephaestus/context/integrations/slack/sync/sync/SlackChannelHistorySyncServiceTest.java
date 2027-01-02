package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.HistoryPage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.MemberPage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackLiveMessage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackSyncWrites;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThread;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import tools.jackson.databind.ObjectMapper;

/**
 * The consent-safety invariants of the nightly history reconciliation: fail-closed floors, per-request consent
 * re-checks, watermark-only-on-clean-completion and the event-path filter parity.
 */
@Tag("unit")
class SlackChannelHistorySyncServiceTest extends BaseUnitTest {

    private static final long WS = 42L;
    private static final String TEAM = "T1";
    private static final MessageGrant CONNECTION = new MessageGrant(WS, 17L, TEAM, 1L, ConnectionPurpose.WORK, null);
    private static final String CHANNEL = "C1";
    private static final Instant NOW = Instant.parse("2026-07-10T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Instant ANNOUNCED = NOW.minus(Duration.ofDays(20));
    private static final String WATERMARK_AFTER_ANNOUNCEMENT = SlackTs.ofInstant(NOW.minus(Duration.ofDays(10)));

    private static final WorkspaceConnectionRef REF = new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T1", 17L);

    @Mock
    private SlackSyncWrites writes;

    @Mock
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Mock
    private SlackThreadRepository threadRepository;

    @Mock
    private SlackMessageService slackMessageService;

    @Mock
    private SlackIngestService ingestService;

    @Mock
    private MessageHistory retention;

    @Mock
    private SlackMessageRepository messageRepository;

    private SlackChannelHistorySyncService service;

    private SlackChannelHistorySyncService.WorkspaceSyncSummary syncWorkspace() {
        return service.syncWorkspace(REF, () -> false, null, false);
    }

    @BeforeEach
    void setUp() {
        lenient()
                .doAnswer(call -> {
                    call.getArgument(1, Runnable.class).run();
                    return null;
                })
                .when(writes)
                .write(any(), any());
        service = serviceWith(new SlackSyncProperties("0 0 4 * * *", 10, 15, Duration.ZERO, true, 5, true, 10));
        lenient().when(slackMessageService.connection(WS)).thenReturn(Optional.of(CONNECTION));
        lenient().when(retention.retentionDays(WS)).thenReturn(OptionalInt.of(30));
        lenient().when(monitoredChannelRepository.databaseNow()).thenReturn(NOW.minusSeconds(60));
        lenient().when(writes.stillActive(any())).thenReturn(true);
        lenient()
                .when(monitoredChannelRepository.advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any()))
                .thenReturn(1);
        // U1 is in every channel of these tests; U2 has left.
        lenient()
                .when(slackMessageService.fetchMemberPage(eq(CONNECTION), anyString(), any(), anyInt()))
                .thenReturn(new MemberPage(List.of("U1"), null));
    }

    private SlackChannelHistorySyncService serviceWith(SlackSyncProperties properties) {
        return new SlackChannelHistorySyncService(
                writes,
                monitoredChannelRepository,
                threadRepository,
                slackMessageService,
                ingestService,
                new SlackHistory(retention, new Retention(24, 90)),
                new SlackHistoryReconciler(
                        messageRepository,
                        writes,
                        monitoredChannelRepository,
                        slackMessageService,
                        ingestService,
                        properties,
                        CLOCK,
                        new ObjectMapper()),
                properties,
                CLOCK);
    }

    /** An ACTIVE channel whose monitoring period started at its announcement, as activation stamps it. */
    private SlackMonitoredChannel channel(@Nullable Instant announcedAt, @Nullable String watermark) {
        return channel(announcedAt, announcedAt, watermark);
    }

    private SlackMonitoredChannel channel(
            @Nullable Instant announcedAt, @Nullable Instant ingestAfter, @Nullable String watermark) {
        SlackMonitoredChannel c = new SlackMonitoredChannel();
        c.setWorkspaceId(WS);
        c.setSlackTeamId(TEAM);
        c.setConnectionId(17L);
        c.setSlackChannelId(CHANNEL);
        c.setConsentState(ConsentState.ACTIVE);
        c.setConsentAnnouncedAt(announcedAt);
        c.setIngestAfter(ingestAfter);
        c.setLastHistorySyncedTs(watermark);
        return c;
    }

    /** A second channel that comes first in the run and takes one history request of it. */
    private SlackMonitoredChannel earlierChannel() {
        SlackMonitoredChannel earlier = channel(ANNOUNCED, null);
        earlier.setSlackChannelId("C0");
        lenient()
                .when(monitoredChannelRepository.advanceHistoryWatermark(eq(WS), eq("C0"), any(), any()))
                .thenReturn(1);
        lenient()
                .when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq("C0"), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));
        return earlier;
    }

    private void stubChannels(SlackMonitoredChannel... channels) {
        when(monitoredChannelRepository.findForHistorySync(WS, ConsentState.ACTIVE))
                .thenReturn(List.of(channels));
    }

    @Test
    void shouldSkipAChannelThatBelongsToAnotherTeamOrAReplacedConnection() {
        when(slackMessageService.connection(WS))
                .thenReturn(Optional.of(new MessageGrant(WS, 18L, TEAM, 1L, ConnectionPurpose.WORK, null)));
        assertThat(syncWorkspace().channels()).isZero();

        when(slackMessageService.connection(WS))
                .thenReturn(Optional.of(new MessageGrant(WS, 17L, "T2", 1L, ConnectionPurpose.WORK, null)));
        assertThat(syncWorkspace().channels()).isZero();
        verify(monitoredChannelRepository, never()).findForHistorySync(WS, ConsentState.ACTIVE);
        verify(slackMessageService, never())
                .fetchHistoryPage(any(), anyString(), anyString(), anyString(), any(), anyInt());
    }

    private static Message plain(String ts, @Nullable String user, String text) {
        Message m = new Message();
        m.setTs(ts);
        m.setUser(user);
        m.setText(text);
        return m;
    }

    @Test
    void shouldSkipAChannelAlreadyReadByThePreviousServer() {
        var channel = channel(ANNOUNCED, WATERMARK_AFTER_ANNOUNCEMENT);
        channel.setHistorySyncedAt(NOW.minusSeconds(30));
        stubChannels(channel);
        var summary = service.syncWorkspace(REF, () -> false, NOW.minusSeconds(60), false);
        assertThat(summary.synced()).isOne();
        verify(slackMessageService, never()).fetchHistoryPage(any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void shouldWaitBeforeTheFirstRequestOfANewHolderAndPermitCancellation() {
        var budget = new SlackSyncBudget(2, Duration.ofMinutes(1));
        Thread.currentThread().interrupt();
        try {
            assertThat(budget.acquire()).isFalse();
            assertThat(budget.used()).isZero();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void activeChannelWithoutAnnouncementStamp_isSkipped_failClosed() {
        stubChannels(channel(null, null));

        var summary = syncWorkspace();

        assertThat(summary.skipped()).isEqualTo(1);
        verify(slackMessageService, never()).fetchHistoryPage(any(), any(), any(), any(), any(), anyInt());
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(anyLong(), any(), any(), any());
    }

    @Test
    void activeChannelWithoutIngestAfter_isSkipped_failClosed() {
        stubChannels(channel(ANNOUNCED, null, null));

        var summary = syncWorkspace();

        assertThat(summary.skipped()).isEqualTo(1);
        verify(slackMessageService, never()).fetchHistoryPage(any(), any(), any(), any(), any(), anyInt());
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(anyLong(), any(), any(), any());
    }

    @Test
    void cancellationBeforeFirstChannel_makesNoSlackRequest() {
        stubChannels(channel(ANNOUNCED, null));

        var summary = service.syncWorkspace(REF, () -> true, null, false);

        assertThat(summary.skipped()).isEqualTo(1);
        assertThat(summary.requestsUsed()).isZero();
        verify(slackMessageService, never()).fetchHistoryPage(any(), any(), any(), any(), any(), anyInt());
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(anyLong(), any(), any(), any());
    }

    @Test
    void cancellationAfterSkippedChannel_countsAllRemainingChannelsAsSkipped() {
        stubChannels(channel(null, null), channel(ANNOUNCED, null));
        AtomicInteger checks = new AtomicInteger();

        var summary = service.syncWorkspace(REF, () -> checks.incrementAndGet() > 1, null, false);

        assertThat(summary.skipped()).isEqualTo(2);
        verify(slackMessageService, never()).fetchHistoryPage(any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void fetchFloor_isTheLatestOfIngestAfterAndWatermark() {
        String watermark = WATERMARK_AFTER_ANNOUNCEMENT;
        stubChannels(channel(ANNOUNCED, watermark));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));

        syncWorkspace();

        verify(slackMessageService)
                .fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(watermark), anyString(), any(), anyInt());
    }

    @Test
    void fetchFloor_usesIngestAfterWhenItIsNewerThanTheWatermark() {
        // A resumed channel's monitoring period starts after its original announcement. The older
        // reconciliation watermark must not pull the floor back into the gap in which monitoring was off.
        Instant ingestAfter = NOW.minus(Duration.ofDays(5));
        stubChannels(channel(ANNOUNCED, ingestAfter, WATERMARK_AFTER_ANNOUNCEMENT));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));

        syncWorkspace();

        String expectedFloor = SlackTs.ofInstant(ingestAfter);
        verify(slackMessageService)
                .fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(expectedFloor), anyString(), any(), anyInt());
    }

    @Test
    void shouldFetchHistoryFromBeforeTheAnnouncementBackToTheRetentionWindow() {
        Instant activationFloor = NOW.minus(Duration.ofDays(31));
        stubChannels(channel(NOW.minus(Duration.ofDays(1)), activationFloor, SlackTs.ofInstant(activationFloor)));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));

        syncWorkspace();

        String retentionFloor = SlackTs.ofInstant(NOW.minus(Duration.ofDays(30)));
        verify(slackMessageService)
                .fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(retentionFloor), anyString(), any(), anyInt());
    }

    @Test
    void cleanWindow_ingestsThroughTheGatedStack_andAdvancesTheWatermark() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(plain("1783000001.000100", "U1", "hello")), null));

        var summary = syncWorkspace();

        verify(ingestService)
                .ingestChannelMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.ChannelMessage("1783000001.000100", null, "U1", "hello")),
                        any(),
                        any());
        ArgumentCaptor<String> latest = ArgumentCaptor.forClass(String.class);
        verify(monitoredChannelRepository).advanceHistoryWatermark(eq(WS), eq(CHANNEL), latest.capture(), any());
        assertThat(SlackTs.toEpochMicros(latest.getValue())).isNotNull();
        assertThat(summary.synced()).isEqualTo(1);
        verify(monitoredChannelRepository, never()).recordHistorySyncError(anyLong(), any(), any());
    }

    @Test
    void shouldRecordChannelErrorWithoutAdvancingWatermarkWhenFetchFails() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenThrow(new IllegalStateException("sensitive provider response"));

        var summary = syncWorkspace();

        assertThat(summary.failed()).isEqualTo(1);
        verify(monitoredChannelRepository)
                .recordHistorySyncError(WS, CHANNEL, "History sync failed (IllegalStateException)");
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(anyLong(), any(), any(), any());
    }

    @Test
    void shouldEndTheRunAndMarkNoChannelWhenItsConnectionEnded() {
        SlackMonitoredChannel next = channel(ANNOUNCED, null);
        next.setSlackChannelId("C2");
        stubChannels(earlierChannel(), channel(ANNOUNCED, null), next);
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenThrow(new SlackSendException(WS, CHANNEL, "no_active_slack_connection"));

        var summary = syncWorkspace();

        assertThat(summary.synced()).isEqualTo(1);
        assertThat(summary.skipped()).isEqualTo(2);
        assertThat(summary.failed()).isEqualTo(1);
        verify(slackMessageService, never())
                .fetchHistoryPage(any(), eq("C2"), anyString(), anyString(), any(), anyInt());
        verify(monitoredChannelRepository, never()).recordHistorySyncError(anyLong(), any(), any());
        verify(monitoredChannelRepository, never()).deferHistorySync(anyLong(), any(), any());
    }

    @Test
    void shouldNotPersistAnUntrustedSlackErrorMessage() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenThrow(new SlackSendException(WS, CHANNEL, "token xoxb-secret"));

        syncWorkspace();

        verify(monitoredChannelRepository)
                .recordHistorySyncError(WS, CHANNEL, "History sync failed (SlackSendException)");
    }

    @Test
    void consentRevokedMidSync_stopsBeforeTheNextRequest_andNeverAdvances() {
        stubChannels(channel(ANNOUNCED, null));
        when(writes.stillActive(any())).thenReturn(false);

        var summary = syncWorkspace();

        assertThat(summary.skipped()).isEqualTo(1);
        verify(slackMessageService, never()).fetchHistoryPage(any(), any(), any(), any(), any(), anyInt());
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(anyLong(), any(), any(), any());
    }

    @Test
    void shouldNotReportSuccessWhenConsentChangesBeforeWatermarkUpdate() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));
        when(monitoredChannelRepository.advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any()))
                .thenReturn(0);

        var summary = syncWorkspace();

        assertThat(summary.synced()).isZero();
        assertThat(summary.skipped()).isEqualTo(1);
        verify(monitoredChannelRepository, never()).recordHistorySyncError(anyLong(), any(), any());
    }

    @Test
    void shouldDeferAWaitingChannelWhenTheWatermarkDoesNotAdvance() {
        when(monitoredChannelRepository.findWaiting(WS, 17L, TEAM, null)).thenReturn(List.of(channel(ANNOUNCED, null)));
        when(slackMessageService.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), any(), any(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));
        when(monitoredChannelRepository.advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any()))
                .thenReturn(0);

        var summary = service.syncWorkspace(REF, () -> false, null, true);

        assertThat(summary.failed()).isOne();
        verify(monitoredChannelRepository).recordHistorySyncError(eq(WS), eq(CHANNEL), anyString());
    }

    @Test
    void shouldCloseTheFirstWindowWithAGapWhenTheRepliesBudgetIsZero() {
        service = serviceWith(new SlackSyncProperties("-", 10, 15, Duration.ZERO, true, 0, true, 0));
        when(monitoredChannelRepository.findWaiting(WS, 17L, TEAM, null)).thenReturn(List.of(channel(ANNOUNCED, null)));
        Message parent = plain("1783000007.000000", "U1", "root");
        parent.setReplyCount(1);
        when(slackMessageService.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), any(), any(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));

        var summary = service.syncWorkspace(REF, () -> false, null, true);

        assertThat(summary.budgetExhausted()).isTrue();
        assertThat(summary.synced()).isOne();
        verify(monitoredChannelRepository)
                .closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq(parent.getTs()));
    }

    @Test
    void budgetExhaustedMidWindow_doesNotAdvanceTheWatermark() {
        service = serviceWith(new SlackSyncProperties("0 0 4 * * *", 2, 15, Duration.ZERO, false, 0, true, 10));
        stubChannels(earlierChannel(), channel(ANNOUNCED, null));
        // This channel gets what the earlier one left, and its first page points at a second page.
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(plain("1783000001.000100", "U1", "one")), "cursor-2"));

        var summary = syncWorkspace();

        assertThat(summary.budgetExhausted()).isTrue();
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any());
    }

    @Test
    void shouldLeaveTheWatermarkAndDeferTheFailedChannelWhenItTookPartOfTheBudget() {
        service = serviceWith(new SlackSyncProperties("0 0 4 * * *", 2, 15, Duration.ZERO, false, 0, true, 0));
        stubChannels(earlierChannel(), channel(ANNOUNCED, null));
        when(slackMessageService.fetchHistoryPage(eq(CONNECTION), eq("C0"), anyString(), anyString(), any(), anyInt()))
                .thenThrow(new IllegalStateException("boom"));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(plain("1783000001.000100", "U1", "one")), "cursor-2"));

        var summary = syncWorkspace();

        assertThat(summary.failed()).isEqualTo(1);
        verify(monitoredChannelRepository).deferHistorySync(WS, "C0", NOW.minusSeconds(60));
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any());
    }

    @Test
    void shouldAdvanceAndRemoveNothingWhenOneRunCannotReadTheWholeWindow() {
        service = serviceWith(new SlackSyncProperties("0 0 4 * * *", 1, 15, Duration.ZERO, false, 0, true, 0));
        stubChannels(channel(ANNOUNCED, null));
        // A stored message that the unread pages can still hold.
        lenient()
                .when(messageRepository.findLiveInThreadRange(eq(WS), eq("T1"), eq(CHANNEL), anyString(), anyString()))
                .thenReturn(List.of(new SlackLiveMessage("1783000001.000050", null)));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(plain("1783000001.000100", "U1", "one")), "cursor-2"));

        var summary = syncWorkspace();

        assertThat(summary.synced()).isEqualTo(1);
        assertThat(summary.budgetExhausted()).isTrue();
        verify(monitoredChannelRepository).advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any());
        verify(monitoredChannelRepository)
                .closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq("1783000001.000100"));
        verify(ingestService, never()).tombstoneMessage(any(), any(), any(), any(), any());
    }

    @Test
    void deletionSubtypeInAPage_removesNothingByItself() {
        stubChannels(channel(ANNOUNCED, null));
        Message deleted = plain("1783000002.000000", "U1", "gone");
        deleted.setSubtype("message_deleted");
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(deleted), null));

        syncWorkspace();

        // Nothing is stored here, so nothing is absent; a message's subtype alone never removes a stored row.
        verify(ingestService, never()).tombstoneMessage(any(), any(), any(), any(), any());
        verify(ingestService, never()).ingestChannelMessage(any(), any(), any(), any(), any(), any());
    }

    @Test
    void eventPathFilters_applyToFetchedMessages() {
        stubChannels(channel(ANNOUNCED, null));
        Message bot = plain("1783000003.000000", null, "bot noise");
        bot.setBotId("B1");
        Message bareUpload = plain("1783000004.000000", "U1", "");
        bareUpload.setSubtype("file_share");
        Message joinNoise = plain("1783000005.000000", "U1", "joined");
        joinNoise.setSubtype("channel_join");
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(bot, bareUpload, joinNoise), null));

        syncWorkspace();

        verify(ingestService, never()).ingestChannelMessage(any(), any(), any(), any(), any(), any());
        verify(ingestService, never()).editMessage(any(), any(), any(), any(), any(), any());
    }

    @Test
    void editedMessage_routesThroughEditMessage() {
        stubChannels(channel(ANNOUNCED, null));
        Message edited = plain("1783000006.000000", "U1", "fixed wording");
        var edit = new Message.Edited();
        edit.setTs("1783000016.000000");
        edited.setEdited(edit);
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(edited), null));

        syncWorkspace();

        verify(ingestService)
                .editMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.Edit(
                                "1783000006.000000", null, "U1", "fixed wording", "1783000016.000000")),
                        any(),
                        any());
        verify(ingestService, never()).ingestChannelMessage(any(), any(), any(), any(), any(), any());
    }

    @Test
    void replyGap_fetchesRepliesThroughTheSameStack_skippingTheParentEcho() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchMemberPage(eq(CONNECTION), eq(CHANNEL), any(), anyInt()))
                .thenReturn(new MemberPage(List.of("U1", "U2"), null));
        Message parent = plain("1783000007.000000", "U1", "root");
        parent.setReplyCount(2);
        parent.setLatestReply("1783000009.000000");
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));
        Message parentEcho = plain("1783000007.000000", "U1", "root");
        Message reply = plain("1783000009.000000", "U2", "late reply");
        when(slackMessageService.fetchRepliesPage(
                        eq(CONNECTION), eq(CHANNEL), eq("1783000007.000000"), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parentEcho, reply), null));

        syncWorkspace();

        verify(ingestService)
                .ingestChannelMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.ChannelMessage("1783000009.000000", null, "U2", "late reply")),
                        any(),
                        any());
        // The parent itself is ingested exactly once (from the history page), not again from the replies echo.
        verify(ingestService)
                .ingestChannelMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.ChannelMessage("1783000007.000000", null, "U1", "root")),
                        any(),
                        any());
    }

    @Test
    void repliesBudgetExhaustedMidPagination_doesNotAdvanceChannelWatermark() {
        service = serviceWith(new SlackSyncProperties("0 0 4 * * *", 10, 15, Duration.ZERO, true, 2, true, 10));
        stubChannels(earlierChannel(), channel(ANNOUNCED, null));
        // The earlier channel takes one of the two replies requests.
        Message earlierParent = plain("1783000005.000000", "U1", "earlier root");
        earlierParent.setReplyCount(1);
        when(slackMessageService.fetchHistoryPage(eq(CONNECTION), eq("C0"), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(earlierParent), null));
        when(slackMessageService.fetchRepliesPage(
                        eq(CONNECTION), eq("C0"), eq(earlierParent.getTs()), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));
        Message parent = plain("1783000007.000000", "U1", "root");
        parent.setReplyCount(2);
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));
        when(slackMessageService.fetchRepliesPage(
                        eq(CONNECTION), eq(CHANNEL), eq(parent.getTs()), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"));

        var summary = syncWorkspace();

        assertThat(summary.budgetExhausted()).isTrue();
        assertThat(summary.failed()).isZero();
        assertThat(summary.skipped()).isEqualTo(1);
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any());
    }

    @Test
    void shouldAdvanceWhenOneRunCannotReadAllReplies() {
        service = serviceWith(new SlackSyncProperties("0 0 4 * * *", 10, 15, Duration.ZERO, true, 1, true, 0));
        stubChannels(channel(ANNOUNCED, null));
        Message parent = plain("1783000007.000000", "U1", "root");
        parent.setReplyCount(2);
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));
        when(slackMessageService.fetchRepliesPage(
                        eq(CONNECTION), eq(CHANNEL), eq(parent.getTs()), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"));

        var summary = syncWorkspace();

        assertThat(summary.synced()).isEqualTo(1);
        verify(monitoredChannelRepository).advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any());
        verify(monitoredChannelRepository)
                .closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq(parent.getTs()));
    }

    @Test
    void shouldReadTheRepliesOfEveryRootInTheFirstWindow() {
        stubChannels(channel(ANNOUNCED, null));
        // Slack answered the page before the live reply, which now makes the stored counts look whole.
        Message parent = plain("1783000010.000000", "U1", "root");
        parent.setReplyCount(1);
        parent.setLatestReply("1783000011.000000");
        stubStoredThread(parent, "1783000012.000000", 2);
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));
        when(slackMessageService.fetchRepliesPage(
                        eq(CONNECTION), eq(CHANNEL), eq(parent.getTs()), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));

        syncWorkspace();

        verify(slackMessageService)
                .fetchRepliesPage(eq(CONNECTION), eq(CHANNEL), eq(parent.getTs()), anyString(), any(), anyInt());
    }

    @Test
    void shouldReadTheRepliesOfALaterWindowWhenTheStoredThreadIsOneReplyShort() {
        stubChannels(channel(ANNOUNCED, SlackTs.ofInstant(ANNOUNCED)));
        Message parent = plain("1783000010.000000", "U1", "root");
        parent.setReplyCount(2);
        parent.setLatestReply("1783000012.000000");
        stubStoredThread(parent, "1783000012.000000", 2); // the root and the later reply
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));
        when(slackMessageService.fetchRepliesPage(
                        eq(CONNECTION), eq(CHANNEL), eq(parent.getTs()), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), null));

        syncWorkspace();

        verify(slackMessageService)
                .fetchRepliesPage(eq(CONNECTION), eq(CHANNEL), eq(parent.getTs()), anyString(), any(), anyInt());
    }

    private void stubStoredThread(Message parent, String lastTs, int messageCount) {
        SlackThread thread = new SlackThread();
        thread.setLastTs(lastTs);
        thread.setMessageCount(messageCount);
        lenient()
                .when(threadRepository.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
                        WS, TEAM, CHANNEL, parent.getTs()))
                .thenReturn(Optional.of(thread));
    }

    @Test
    void shouldLeaveOutAnAuthorWhoLeftTheChannelAndRecordAGapAtTheirMessage() {
        stubChannels(channel(ANNOUNCED, null));
        Message member = plain("1783000001.000100", "U1", "still here");
        Message left = plain("1783000002.000100", "U2", "gone since");
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(left, member), null));

        syncWorkspace();

        verify(ingestService)
                .ingestChannelMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.ChannelMessage(member.getTs(), null, "U1", "still here")),
                        any(),
                        any());
        verify(ingestService, never())
                .ingestChannelMessage(
                        any(),
                        any(),
                        any(),
                        argThat(message ->
                                left.getTs().equals(message.ts()) && "U2".equals(message.authorSlackUserId())),
                        any(),
                        any());
        verify(monitoredChannelRepository).closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq(left.getTs()));
    }

    @Test
    void shouldLeaveOutTheReplyOfAnAuthorWhoLeftTheChannelAndRecordAGapAtItsThread() {
        stubChannels(channel(ANNOUNCED, null));
        Message parent = plain("1783000010.000000", "U1", "root");
        parent.setReplyCount(1);
        Message reply = plain("1783000011.000000", "U2", "an answer from someone who left");
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));
        when(slackMessageService.fetchRepliesPage(
                        eq(CONNECTION), eq(CHANNEL), eq(parent.getTs()), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent, reply), null));

        syncWorkspace();

        verify(ingestService, never())
                .ingestChannelMessage(
                        any(),
                        any(),
                        any(),
                        argThat(message ->
                                reply.getTs().equals(message.ts()) && "U2".equals(message.authorSlackUserId())),
                        any(),
                        any());
        verify(monitoredChannelRepository)
                .closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq(parent.getTs()));
    }

    @Test
    void shouldCloseTheFirstReadAtTheFloorSoAThreadThatBeganBeforeItIsPartial() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(plain("1783000001.000100", "U1", "one")), null));

        syncWorkspace();

        // Nothing was left unread inside the window, but what lies before its floor was never asked for.
        verify(monitoredChannelRepository)
                .closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq(SlackTs.ofInstant(ANNOUNCED)));
    }

    @Test
    void shouldReadNothingWhenTheMemberListOfAFirstReadFails() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchMemberPage(eq(CONNECTION), eq(CHANNEL), any(), anyInt()))
                .thenThrow(new SlackSendException(WS, CHANNEL, "transport_failure"));

        var summary = syncWorkspace();

        assertThat(summary.failed()).isEqualTo(1);
        verify(slackMessageService, never()).fetchHistoryPage(any(), any(), any(), any(), any(), anyInt());
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any());
    }

    @Test
    void shouldTreatAnEmptyMemberListAsAFailedReadAndRetryLater() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchMemberPage(eq(CONNECTION), eq(CHANNEL), any(), anyInt()))
                .thenReturn(new MemberPage(List.of(), null));

        var summary = syncWorkspace();

        assertThat(summary.failed()).isEqualTo(1);
        verify(slackMessageService, never()).fetchHistoryPage(any(), any(), any(), any(), any(), anyInt());
        verify(monitoredChannelRepository, never()).advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any());
        verify(monitoredChannelRepository, never()).closeFirstHistoryWindow(anyLong(), any(), any(), any());
    }

    @Test
    void shouldRecordNoGapForABotANullAuthorOrSlackbot() {
        stubChannels(channel(ANNOUNCED, null));
        Message bot = plain("1783000001.000100", "U2", "from an app");
        bot.setBotId("B1");
        Message nobody = plain("1783000002.000100", null, "no author");
        Message slackbot = plain("1783000003.000100", "USLACKBOT", "a reminder");
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(slackbot, nobody, bot), null));

        syncWorkspace();

        // Ingest decides about a message without a person; the sync only keeps the people who left out of it.
        verify(ingestService)
                .ingestChannelMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.ChannelMessage(nobody.getTs(), null, null, "no author")),
                        any(),
                        any());
        verify(ingestService)
                .ingestChannelMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.ChannelMessage(slackbot.getTs(), null, "USLACKBOT", "a reminder")),
                        any(),
                        any());
        verify(ingestService, never())
                .ingestChannelMessage(
                        any(), any(), any(), argThat(message -> bot.getTs().equals(message.ts())), any(), any());
        verify(monitoredChannelRepository)
                .closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq(SlackTs.ofInstant(ANNOUNCED)));
    }

    @Test
    void shouldKeepAnAuthorWhoIsOnALaterPageOfTheMemberList() {
        stubChannels(channel(ANNOUNCED, null));
        when(slackMessageService.fetchMemberPage(eq(CONNECTION), eq(CHANNEL), isNull(), anyInt()))
                .thenReturn(new MemberPage(List.of("U1"), "more"));
        when(slackMessageService.fetchMemberPage(eq(CONNECTION), eq(CHANNEL), eq("more"), anyInt()))
                .thenReturn(new MemberPage(List.of("U3"), null));
        Message later = plain("1783000001.000100", "U3", "on page two");
        Message left = plain("1783000002.000100", "U2", "gone since");
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(left, later), null));

        syncWorkspace();

        verify(ingestService)
                .ingestChannelMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.ChannelMessage(later.getTs(), null, "U3", "on page two")),
                        any(),
                        any());
        verify(ingestService, never())
                .ingestChannelMessage(
                        any(),
                        any(),
                        any(),
                        argThat(message ->
                                left.getTs().equals(message.ts()) && "U2".equals(message.authorSlackUserId())),
                        any(),
                        any());
        verify(monitoredChannelRepository).closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq(left.getTs()));
    }

    @Test
    void shouldNotReadTheMemberListAfterTheFirstWindow() {
        stubChannels(channel(ANNOUNCED, SlackTs.ofInstant(ANNOUNCED)));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(plain("1783000001.000100", "U2", "later")), null));

        syncWorkspace();

        verify(slackMessageService, never()).fetchMemberPage(any(), any(), any(), anyInt());
        verify(ingestService)
                .ingestChannelMessage(
                        any(),
                        eq(TEAM),
                        eq(CHANNEL),
                        eq(new SlackIngestService.ChannelMessage("1783000001.000100", null, "U2", "later")),
                        any(),
                        any());
    }

    @Test
    void shouldRecordAGapWhenTheFirstWindowDoesNotReadReplies() {
        service = serviceWith(new SlackSyncProperties("0 0 4 * * *", 10, 15, Duration.ZERO, false, 0, true, 0));
        stubChannels(channel(ANNOUNCED, null));
        Message parent = plain("1783000010.000000", "U1", "root");
        parent.setReplyCount(1);
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));

        syncWorkspace();

        verify(monitoredChannelRepository)
                .closeFirstHistoryWindow(eq(WS), eq(CHANNEL), anyString(), eq(parent.getTs()));
    }

    @Test
    void threadWithNoNewReplies_doesNotSpendARepliesRequest() {
        stubChannels(channel(ANNOUNCED, SlackTs.ofInstant(ANNOUNCED)));
        Message parent = plain("1783000010.000000", "U1", "root");
        parent.setReplyCount(1);
        parent.setLatestReply("1783000011.000000");
        SlackThread thread = new SlackThread();
        thread.setLastTs("1783000011.000000"); // aggregate already caught up
        thread.setMessageCount(2);
        when(threadRepository.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
                        WS, TEAM, CHANNEL, "1783000010.000000"))
                .thenReturn(Optional.of(thread));
        when(slackMessageService.fetchHistoryPage(
                        eq(CONNECTION), eq(CHANNEL), anyString(), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(parent), null));

        syncWorkspace();

        verify(slackMessageService, never()).fetchRepliesPage(any(), any(), any(), any(), any(), anyInt());
    }
}
