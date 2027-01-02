package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ListingContract;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.HistoryPage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackLiveMessage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackSyncWrites;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.ObjectMapper;

/** What proves that Slack no longer holds a stored message, and what must not. */
class SlackHistoryReconcilerTest extends BaseUnitTest implements ListingContract {

    private static final long WS = 42L;
    private static final String TEAM = "T1";
    private static final MessageGrant CONNECTION = new MessageGrant(WS, 17L, TEAM, 1L, ConnectionPurpose.WORK, null);
    private static final String CHANNEL = "C1";
    private static final String OTHER_CHANNEL = "C2";
    private static final Instant NOW = Instant.parse("2026-07-10T04:00:00Z");
    private static final Instant DATABASE_NOW = NOW.minusSeconds(60);
    private static final Instant ANNOUNCED = NOW.minus(Duration.ofDays(20));
    private static final String WATERMARK = SlackTs.ofInstant(NOW.minus(Duration.ofDays(4)));
    private static final String OLDER_FROM = SlackTs.ofInstant(ANNOUNCED);
    private static final String DAY_ONE = SlackTs.ofInstant(NOW.minus(Duration.ofDays(10)));
    private static final String DAY_ONE_LATER =
            SlackTs.ofInstant(NOW.minus(Duration.ofDays(10)).plusSeconds(60));
    private static final String DAY_ONE_LATEST =
            SlackTs.ofInstant(NOW.minus(Duration.ofDays(10)).plusSeconds(120));
    private static final String DAY_TWO = SlackTs.ofInstant(NOW.minus(Duration.ofDays(9)));
    private static final String DAY_TWO_START = SlackTs.ofInstant(Instant.parse("2026-07-01T00:00:00Z"));
    private static final String DAY_ONE_START = SlackTs.ofInstant(Instant.parse("2026-06-30T00:00:00Z"));
    private static final String AFTER_WATERMARK = SlackTs.ofInstant(NOW.minus(Duration.ofDays(3)));
    private static final String AFTER_WATERMARK_2 = SlackTs.ofInstant(NOW.minus(Duration.ofDays(2)));

    private static final WorkspaceConnectionRef REF = new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T1", 17L);

    @Mock
    private SlackSyncWrites writes;

    @Mock
    private SlackMonitoredChannelRepository channels;

    @Mock
    private SlackThreadRepository threads;

    @Mock
    private SlackMessageRepository messages;

    @Mock
    private SlackMessageService slack;

    @Mock
    private SlackIngestService ingest;

    @Mock
    private MessageHistory connections;

    private final ControlledClock clock = new ControlledClock(NOW);
    private SlackChannelHistorySyncService service;

    /** The channel's history as Slack holds it now; a read returns the messages of its range. */
    private final List<Message> history = new ArrayList<>();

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
        service = serviceWith(properties(10, 5, 10));
        lenient().when(slack.connection(WS)).thenReturn(Optional.of(CONNECTION));
        lenient().when(connections.retentionDays(WS)).thenReturn(OptionalInt.of(30));
        lenient().when(channels.databaseNow()).thenReturn(DATABASE_NOW);
        lenient().when(writes.stillActive(any())).thenReturn(true);
        lenient()
                .when(channels.advanceHistoryWatermark(eq(WS), anyString(), any(), any()))
                .thenReturn(1);
        lenient()
                .when(channels.findForHistorySync(WS, ConsentState.ACTIVE))
                .thenReturn(List.of(channel(CHANNEL, null, null)));
        lenient()
                .when(slack.fetchHistoryPage(eq(CONNECTION), anyString(), anyString(), anyString(), any(), anyInt()))
                .thenAnswer(read -> new HistoryPage(
                        history.stream()
                                .filter(m -> SlackTs.compare(m.getTs(), read.getArgument(2)) >= 0
                                        && SlackTs.compare(m.getTs(), read.getArgument(3)) <= 0)
                                .toList(),
                        null));
    }

    private static SlackSyncProperties properties(int history, int replies, int reconcile) {
        return new SlackSyncProperties("0 0 4 * * *", history, 15, Duration.ZERO, true, replies, true, reconcile);
    }

    private SlackChannelHistorySyncService serviceWith(SlackSyncProperties properties) {
        return new SlackChannelHistorySyncService(
                writes,
                channels,
                threads,
                slack,
                ingest,
                new SlackHistory(connections, new Retention(24, 90)),
                new SlackHistoryReconciler(
                        messages, writes, channels, slack, ingest, properties, clock, new ObjectMapper()),
                properties,
                clock);
    }

    private static SlackMonitoredChannel channel(
            String channelId, @Nullable String cursor, @Nullable Instant checkedAt) {
        SlackMonitoredChannel channel = new SlackMonitoredChannel();
        channel.setId(51L);
        channel.setWorkspaceId(WS);
        channel.setSlackTeamId(TEAM);
        channel.setConnectionId(17L);
        channel.setSlackChannelId(channelId);
        channel.setConsentState(ConsentState.ACTIVE);
        channel.setConsentAnnouncedAt(ANNOUNCED);
        channel.setIngestAfter(ANNOUNCED);
        channel.setLastHistorySyncedTs(WATERMARK);
        channel.setHistoryCheckCursorTs(cursor);
        channel.setHistoryCheckedAt(checkedAt);
        return channel;
    }

    private Message inSlack(String ts) {
        Message m = new Message();
        m.setTs(ts);
        m.setUser("U1");
        m.setText("text");
        history.add(m);
        return m;
    }

    private static SlackLiveMessage row(String ts) {
        return new SlackLiveMessage(ts, null);
    }

    private static SlackLiveMessage reply(String ts, String rootTs) {
        return new SlackLiveMessage(ts, rootTs);
    }

    private void storedInWindow(SlackLiveMessage... rows) {
        lenient()
                .when(messages.findLiveInThreadRange(eq(WS), eq("T1"), eq(CHANNEL), eq(WATERMARK), anyString()))
                .thenReturn(List.of(rows));
    }

    private void storedOlder(String channelId, SlackLiveMessage... rows) {
        lenient()
                .when(messages.findLiveInThreadRange(WS, "T1", channelId, OLDER_FROM, WATERMARK))
                .thenReturn(List.of(rows));
    }

    private void storedOlder(SlackLiveMessage... rows) {
        storedOlder(CHANNEL, rows);
    }

    private void verifyNothingRemoved() {
        verify(ingest, never()).tombstoneMessage(any(), any(), any(), any(), any());
    }

    private void verifyOlderReads(int count) {
        verify(slack, times(count))
                .fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(DAY_ONE), anyString(), any(), anyInt());
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public String unlistedCopy() {
        return AFTER_WATERMARK_2;
    }

    @Override
    public Set<String> removedCopies(Answer answer) {
        Set<String> removed = new HashSet<>();
        lenient()
                .doAnswer(call -> {
                    removed.add(call.getArgument(3, SlackIngestService.Deletion.class)
                            .ts());
                    return null;
                })
                .when(ingest)
                .tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), any(), any());
        storedInWindow(row(AFTER_WATERMARK), row(AFTER_WATERMARK_2));
        Message kept = inSlack(AFTER_WATERMARK);
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(WATERMARK), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(kept), "next"))
                .thenAnswer(call -> switch (answer) {
                    case COMPLETE -> new HistoryPage(List.of(), null);
                    // SlackMessageServiceTest proves that the client refuses a page with more to read and no cursor.
                    case INCOMPLETE -> throw new SlackSendException(WS, CHANNEL, "history_truncated");
                    case SLOW -> throw new SlackSendException(WS, CHANNEL, "transport_failure");
                    case LIMITED -> throw new SlackSendException(WS, CHANNEL, "ratelimited");
                });

        syncWorkspace();

        return removed;
    }

    @Test
    void shouldRemoveAMessageDeletedDuringAnOutageWhenEveryPageOfItsWindowWasRead() {
        storedInWindow(row(AFTER_WATERMARK), row(AFTER_WATERMARK_2));
        Message kept = inSlack(AFTER_WATERMARK);
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(WATERMARK), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"))
                .thenReturn(new HistoryPage(List.of(kept), null));

        syncWorkspace();

        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(AFTER_WATERMARK_2), any());
        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(AFTER_WATERMARK), any());
    }

    /** An event can be lost also for a message that Hephaestus wrote. Only its thread keeps it. */
    @Test
    void shouldRemoveAnAnswerOfHephaestusThatSlackNoLongerHolds() {
        var own = mock(SlackMessageRepository.OwnKey.class);
        when(own.getTs()).thenReturn(AFTER_WATERMARK_2);
        when(own.getRoot()).thenReturn(AFTER_WATERMARK_2);
        when(messages.findOwnInThreadRange(eq(WS), eq(TEAM), eq(CHANNEL), eq(WATERMARK), anyString()))
                .thenReturn(List.of(own));
        inSlack(AFTER_WATERMARK);

        syncWorkspace();

        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(AFTER_WATERMARK_2), any());
    }

    @Test
    void shouldRemoveNothingWhenTheWindowsLastPageFails() {
        storedInWindow(row(AFTER_WATERMARK));
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(WATERMARK), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"))
                .thenThrow(new SlackSendException(WS, CHANNEL, "ratelimited"));

        syncWorkspace();

        verifyNothingRemoved();
    }

    @Test
    void shouldReadTheChannelAgainInTheNextJobWhenTheServerClockIsAhead() {
        var channel = channel(CHANNEL, null, null);
        when(channels.findForHistorySync(WS, ConsentState.ACTIVE)).thenReturn(List.of(channel));
        when(channels.advanceHistoryWatermark(eq(WS), eq(CHANNEL), any(), any()))
                .thenAnswer(call -> {
                    channel.setLastHistorySyncedTs(call.getArgument(2));
                    channel.setHistorySyncedAt(call.getArgument(3));
                    return 1;
                });
        when(channels.completeHistoryCheck(eq(WS), eq(CHANNEL), any())).thenAnswer(call -> {
            channel.setHistoryCheckedAt(call.getArgument(2));
            return 1;
        });
        lenient()
                .when(messages.findLiveInThreadRange(eq(WS), eq(TEAM), eq(CHANNEL), eq(OLDER_FROM), anyString()))
                .thenReturn(List.of(row(DAY_ONE)));
        inSlack(DAY_ONE);

        service.syncWorkspace(REF, () -> false, DATABASE_NOW, false);
        assertThat(channel.getLastHistorySyncedTs()).isEqualTo(SlackTs.ofInstant(NOW));
        assertThat(channel.getHistorySyncedAt()).isEqualTo(DATABASE_NOW);
        assertThat(channel.getHistoryCheckedAt()).isEqualTo(DATABASE_NOW);

        Instant nextJob = DATABASE_NOW.plusSeconds(10);
        clock.set(NOW.plusSeconds(10));
        when(channels.databaseNow()).thenReturn(nextJob);
        service.syncWorkspace(REF, () -> false, nextJob, false);

        verify(slack)
                .fetchHistoryPage(
                        eq(CONNECTION),
                        eq(CHANNEL),
                        eq(SlackTs.ofInstant(NOW)),
                        eq(SlackTs.ofInstant(clock.instant())),
                        any(),
                        anyInt());
        verifyOlderReads(2);
    }

    @Test
    void shouldRemoveAnOlderDeletedMessageWithoutIngestingAnythingItRead() {
        storedOlder(row(DAY_ONE), row(DAY_TWO));
        inSlack(DAY_TWO);
        inSlack(DAY_ONE_LATER); // in Slack but not stored: a paused gap, or an author who opted out

        syncWorkspace();

        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE), any());
        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_TWO), any());
        verify(ingest, never()).ingestChannelMessage(any(), any(), any(), any(), any(), any());
        verify(ingest, never()).editMessage(any(), any(), any(), any(), any(), any());
        verify(channels).completeHistoryCheck(WS, CHANNEL, DATABASE_NOW);
    }

    @Test
    void shouldRemoveNothingWhenALaterPageIsRateLimited() {
        storedOlder(row(DAY_ONE), row(DAY_ONE_LATER));
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(DAY_ONE), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"))
                .thenThrow(new SlackSendException(WS, CHANNEL, "ratelimited"));

        var summary = syncWorkspace();

        verifyNothingRemoved();
        assertThat(summary.failed()).isEqualTo(1);
        verify(channels).recordHistorySyncError(WS, CHANNEL, "Deletion check failed (ratelimited)");
        verify(channels, never()).recordHistoryCheckCursor(anyLong(), anyString(), anyString());
        verify(channels).deferHistoryCheck(WS, CHANNEL, DATABASE_NOW);
    }

    @Test
    void shouldEndTheCheckAndMarkNoChannelWhenItsConnectionEnded() {
        when(channels.findForHistorySync(WS, ConsentState.ACTIVE))
                .thenReturn(List.of(channel(CHANNEL, null, null), channel(OTHER_CHANNEL, null, null)));
        storedOlder(CHANNEL, row(DAY_ONE));
        storedOlder(OTHER_CHANNEL, row(DAY_ONE));
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(DAY_ONE), anyString(), any(), anyInt()))
                .thenThrow(new SlackSendException(WS, CHANNEL, "no_active_slack_connection"));

        var summary = syncWorkspace();

        verifyNothingRemoved();
        assertThat(summary.failed()).isEqualTo(1);
        verify(slack, never()).fetchHistoryPage(any(), eq(OTHER_CHANNEL), eq(DAY_ONE), anyString(), any(), anyInt());
        verify(channels, never()).recordHistorySyncError(anyLong(), anyString(), anyString());
        verify(channels, never()).deferHistoryCheck(anyLong(), anyString(), any());
    }

    @Test
    void shouldContinueTheNextNightWhereTheBudgetStopped() {
        service = serviceWith(properties(10, 5, 1));
        storedOlder(row(DAY_ONE), row(DAY_TWO));

        var summary = syncWorkspace();

        verify(channels).recordHistoryCheckCursor(WS, CHANNEL, DAY_TWO_START);
        verify(channels, never()).completeHistoryCheck(anyLong(), anyString(), any());
        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_TWO), any());
        verifyOlderReads(0);
        assertThat(summary.budgetExhausted())
                .as("a pass that covers part of the history each night is planned, not a warning")
                .isFalse();
    }

    @Test
    void shouldStartBelowTheCursorOfAnUnfinishedPass() {
        when(channels.findForHistorySync(WS, ConsentState.ACTIVE))
                .thenReturn(List.of(channel(CHANNEL, DAY_TWO_START, null)));
        storedOlder(row(DAY_ONE), row(DAY_TWO));

        syncWorkspace();

        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE), any());
        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_TWO), any());
        verify(channels).recordHistoryCheckCursor(WS, CHANNEL, DAY_ONE_START);
        verify(channels).completeHistoryCheck(WS, CHANNEL, DATABASE_NOW);
    }

    @Test
    void shouldRemoveNothingFromADayTheBudgetCouldNotFinish() {
        service = serviceWith(properties(10, 5, 2));
        storedOlder(row(DAY_ONE), row(DAY_TWO));
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(DAY_ONE), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"));

        syncWorkspace();

        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE), any());
        verify(channels, never()).recordHistoryCheckCursor(WS, CHANNEL, DAY_ONE_START);
    }

    @Test
    void shouldPassADayThatAWholeNightsBudgetCannotRead() {
        service = serviceWith(properties(10, 5, 1));
        storedOlder(row(DAY_ONE));
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(DAY_ONE), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"));

        syncWorkspace();

        verifyNothingRemoved();
        verify(channels).recordHistoryCheckCursor(WS, CHANNEL, DAY_ONE_START);
    }

    @Test
    void shouldRemoveNothingWhenConsentChangesDuringTheRead() {
        storedOlder(row(DAY_ONE));
        when(writes.stillActive(any()))
                .thenReturn(true) // the window's request
                .thenReturn(true) // the answer to the window request
                .thenReturn(true) // the first page of the older day
                .thenReturn(false);
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(DAY_ONE), anyString(), any(), anyInt()))
                .thenReturn(new HistoryPage(List.of(), "next"));

        syncWorkspace();

        verifyNothingRemoved();
    }

    @Test
    void shouldRemoveNothingWhenTheBotLostAccessToAPrivateChannelAndStillCheckTheNextChannel() {
        when(channels.findForHistorySync(WS, ConsentState.ACTIVE))
                .thenReturn(List.of(channel(CHANNEL, null, null), channel(OTHER_CHANNEL, null, null)));
        storedOlder(CHANNEL, row(DAY_ONE), row(DAY_TWO));
        storedOlder(OTHER_CHANNEL, row(DAY_ONE));
        when(slack.fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(DAY_TWO), anyString(), any(), anyInt()))
                .thenThrow(new SlackSendException(WS, CHANNEL, "not_in_channel"));

        var summary = syncWorkspace();

        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE), any());
        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_TWO), any());
        verifyOlderReads(0);
        verify(channels).recordHistorySyncError(WS, CHANNEL, "Deletion check failed (not_in_channel)");
        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(OTHER_CHANNEL), deletionOf(DAY_ONE), any());
        assertThat(summary.failed()).isEqualTo(1);
    }

    @Test
    void shouldCheckTheChannelThatFinishedAPassLongestAgoFirst() {
        service = serviceWith(properties(10, 5, 1));
        when(channels.findForHistorySync(WS, ConsentState.ACTIVE))
                .thenReturn(List.of(
                        channel(CHANNEL, null, NOW.minus(Duration.ofDays(1))),
                        channel(OTHER_CHANNEL, null, NOW.minus(Duration.ofDays(3)))));
        storedOlder(CHANNEL, row(DAY_ONE));
        storedOlder(OTHER_CHANNEL, row(DAY_ONE));

        syncWorkspace();

        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(OTHER_CHANNEL), deletionOf(DAY_ONE), any());
        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE), any());
    }

    @Test
    void shouldNotReadAPausedOrArchivedChannel() {
        when(channels.findForHistorySync(WS, ConsentState.ACTIVE)).thenReturn(List.of());

        syncWorkspace();

        verify(slack).connection(WS);
        verifyNoMoreInteractions(slack);
        verifyNoInteractions(messages);
        verifyNothingRemoved();
    }

    @Test
    void shouldRemoveADeletedRootThatSlackKeepsAsAMarkerForItsReplies() {
        storedOlder(row(DAY_ONE), reply(DAY_ONE_LATER, DAY_ONE));
        Message marker = inSlack(DAY_ONE);
        marker.setSubtype("tombstone");
        marker.setReplyCount(1);

        syncWorkspace();

        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE), any());
        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE_LATER), any());
        verify(slack, never()).fetchRepliesPage(any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void shouldRemoveOnlyTheDeletedReplyAfterReadingItsWholeThread() {
        storedOlder(row(DAY_ONE), reply(DAY_ONE_LATER, DAY_ONE), reply(DAY_ONE_LATEST, DAY_ONE));
        inSlack(DAY_ONE).setReplyCount(1);
        Message root = new Message();
        root.setTs(DAY_ONE);
        Message kept = new Message();
        kept.setTs(DAY_ONE_LATER);
        when(slack.fetchRepliesPage(CONNECTION, CHANNEL, DAY_ONE, DAY_ONE, null, 15))
                .thenReturn(new HistoryPage(List.of(root), "next"));
        when(slack.fetchRepliesPage(CONNECTION, CHANNEL, DAY_ONE, DAY_ONE, "next", 15))
                .thenReturn(new HistoryPage(List.of(kept), null));

        syncWorkspace();

        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE_LATEST), any());
        verify(ingest, times(1)).tombstoneMessage(any(), any(), any(), any(), any());
    }

    @Test
    void shouldKeepTheCursorWhenTheBudgetEndsBeforeADaysRepliesWereCompared() {
        service = serviceWith(properties(10, 5, 2));
        storedOlder(row(DAY_TWO), row(DAY_ONE), reply(DAY_ONE_LATER, DAY_ONE));
        inSlack(DAY_TWO);
        inSlack(DAY_ONE);

        syncWorkspace();

        verify(channels).recordHistoryCheckCursor(WS, CHANNEL, DAY_TWO_START);
        verify(channels, never()).recordHistoryCheckCursor(WS, CHANNEL, DAY_ONE_START);
        verify(ingest, never()).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE_LATER), any());
    }

    @Test
    void shouldRemoveTheRepliesOfARootOnlyWhenSlackConfirmsTheThreadIsGone() {
        storedOlder(row(DAY_ONE), reply(DAY_ONE_LATER, DAY_ONE));
        when(slack.fetchRepliesPage(CONNECTION, CHANNEL, DAY_ONE, DAY_ONE, null, 15))
                .thenThrow(new SlackSendException(WS, CHANNEL, "thread_not_found"));

        syncWorkspace();

        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE), any());
        verify(ingest).tombstoneMessage(any(), eq(TEAM), eq(CHANNEL), deletionOf(DAY_ONE_LATER), any());
    }

    @Test
    void shouldApplyALostEditToAStoredMessageAndIgnoreSlacksDeletedMarker() {
        storedOlder(row(DAY_ONE), row(DAY_TWO));
        var edit = new Message.Edited();
        edit.setTs(DAY_TWO);
        Message edited = inSlack(DAY_ONE);
        edited.setText("edited");
        edited.setEdited(edit);
        Message marker = inSlack(DAY_TWO);
        marker.setSubtype("tombstone");
        marker.setEdited(edit);

        syncWorkspace();

        verify(ingest)
                .refreshEdit(
                        eq(WS),
                        eq("T1"),
                        eq(CHANNEL),
                        eq(new SlackIngestService.Edit(DAY_ONE, null, "U1", "edited", DAY_TWO)),
                        any());
        verify(ingest, never())
                .refreshEdit(
                        eq(WS),
                        eq("T1"),
                        eq(CHANNEL),
                        eq(new SlackIngestService.Edit(DAY_TWO, null, "U1", "text", DAY_TWO)),
                        any());
    }

    @Test
    void shouldNotRunTheOlderPassWhenItsBudgetIsZero() {
        service = serviceWith(properties(10, 5, 0));

        var summary = syncWorkspace();

        verify(messages, never()).findLiveInThreadRange(WS, "T1", CHANNEL, OLDER_FROM, WATERMARK);
        assertThat(summary.budgetExhausted()).isFalse();
    }

    @Test
    void shouldKeepAConsentKickToItsChannelsWindow() {
        when(channels.findWaiting(WS, 17L, TEAM, null)).thenReturn(List.of(channel(CHANNEL, null, null)));
        service.syncWorkspace(REF, () -> false, null, true);
        verify(slack).fetchHistoryPage(eq(CONNECTION), eq(CHANNEL), eq(WATERMARK), anyString(), any(), anyInt());

        verify(messages, never()).findLiveInThreadRange(WS, "T1", CHANNEL, OLDER_FROM, WATERMARK);
    }

    private static SlackIngestService.Deletion deletionOf(String ts) {
        return argThat(deletion -> deletion.ts().equals(ts));
    }
}
