package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerNotifications;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLinkDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnPartialDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationWorkLinks;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WebServerDrainProbe;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigUtils;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

class ConversationLiveHubTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;
    private static final long ACCOUNT = 70L;
    private static final long COLLEAGUE = 71L;
    private static final Duration WAIT = Duration.ofSeconds(5);

    private final ConversationTimeline timeline = mock(ConversationTimeline.class);
    private final OpenableItems tools = mock(OpenableItems.class);
    private final ConversationScopeFence scopeFence = mock(ConversationScopeFence.class);
    private final MentorAuthorization authorization = mock(MentorAuthorization.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final AtomicBoolean current = new AtomicBoolean(true);
    /** How many authority checks still find a writer holding a row; each such check answers busy. */
    private final AtomicInteger busy = new AtomicInteger();
    /** Whether a writer holds the row through every try that will try again, and releases it just before the last. */
    private final AtomicBoolean busyUntilTheLastTry = new AtomicBoolean();
    /** The policy of each authority check that found the row held, in order: only a FAIL_WORK one counts as busy. */
    private final List<MentorAuthorization.OnBusy> onBusy = new CopyOnWriteArrayList<>();

    private static final ScopeStamp STAMP = new ScopeStamp(
            ACCOUNT, 3, ScopeStamp.NO_READER_POLICY, ScopeStamp.NO_GRANT, new AuthorityScope.Workspace(WORKSPACE, 5));
    private final AtomicLong epoch = new AtomicLong();
    private final RecordingEmitter emitter = new RecordingEmitter();
    private final ObjectMapper mapper = new ObjectMapper();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ConversationLiveHub hub = new ConversationLiveHub(
            mock(ConversationLedgerNotifications.class),
            timeline,
            new ConversationWorkLinks(tools),
            scopeFence,
            authorization,
            owners,
            TransactionOperations.withoutTransaction(),
            TransactionOperations.withoutTransaction(),
            mapper,
            meters,
            2);

    /** Stubs are set before the hub's reader thread runs: Mockito stubbing is not safe while another thread calls the mock. */
    @BeforeEach
    void stubTimeline() {
        when(scopeFence.admit(any(), any(), any())).thenAnswer(call -> {
            ConversationScopeFence.Scope scope = call.getArgument(0);
            BooleanSupplier current = call.getArgument(1);
            Runnable handoff = call.getArgument(2);
            if (epoch.get() != scope.epoch() || !current.getAsBoolean()) return false;
            handoff.run();
            return true;
        });
        when(authorization.captureApp(eq(ACCOUNT), any(), eq(WORKSPACE), any()))
                .thenAnswer(call -> held(call.getArgument(3))
                        ? new MentorAuthorization.Capture.Busy()
                        : current.get()
                                ? new MentorAuthorization.Capture.Stamped(STAMP)
                                : new MentorAuthorization.Capture.Refused());
        when(authorization.recheck(eq(STAMP), any(), any()))
                .thenAnswer(call -> held(call.getArgument(2))
                        ? MentorAuthorization.Recheck.BUSY
                        : current.get() ? MentorAuthorization.Recheck.CURRENT : MentorAuthorization.Recheck.STALE);
        when(timeline.conversation(anyLong(), anyLong()))
                .thenReturn(new ConversationDTO(null, 0, 0, List.of(), List.of(), null, null, 0));
        when(timeline.liveEntry(anyLong(), anyLong(), any()))
                .thenAnswer(call -> Optional.of(entry(call.getArgument(2))));
    }

    private boolean held(MentorAuthorization.OnBusy check) {
        boolean held = busyUntilTheLastTry.get()
                ? check == MentorAuthorization.OnBusy.RETRY
                : busy.getAndUpdate(left -> Math.max(left - 1, 0)) > 0;
        if (held) onBusy.add(check);
        return held;
    }

    @AfterEach
    void shutDown() {
        emitter.release();
        hub.shutdown();
    }

    private static ConversationEntryDTO entry(UUID id, ConversationLinkDTO... links) {
        return new ConversationEntryDTO(
                id,
                UUID.randomUUID(),
                null,
                1,
                ConversationEntryDTO.Kind.ANSWER,
                ConversationEntry.Surface.APP,
                "Your reviews are quick.",
                null,
                UUID.randomUUID(),
                null,
                null,
                Instant.parse("2026-10-08T07:00:00Z"),
                null,
                null,
                false,
                null,
                List.of(links),
                null,
                null,
                0);
    }

    private static ConversationLinkDTO aboutItem(long item) {
        return new ConversationLinkDTO(
                ConversationLinkDTO.Kind.RESULT, UUID.randomUUID(), true, "Your words.", null, item, false);
    }

    @Test
    void shouldNameOnlyTheWorkThatTheToolShowsNowWhenAMessageArrives() {
        var id = UUID.randomUUID();
        when(timeline.liveEntry(WORKSPACE, ACCOUNT, id))
                .thenReturn(Optional.of(entry(id, aboutItem(4210), aboutItem(4330))));
        var opening = mock(OpenableItems.Opening.class);
        when(opening.items()).thenReturn(Set.of(4210L));
        when(tools.open(WORKSPACE, ACCOUNT, Set.of(4210L, 4330L))).thenReturn(opening);
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        hub.entryChanged(new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(id)));
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "entry"));
        assertThat(String.join("", emitter.frames()))
                .contains("4210", "Your words.", "\"itemUnavailable\":true")
                .doesNotContain("4330");
    }

    @Test
    void shouldNameNoWorkOfALiveMessageWhenTheToolCannotAnswer() {
        var id = UUID.randomUUID();
        when(timeline.liveEntry(WORKSPACE, ACCOUNT, id)).thenReturn(Optional.of(entry(id, aboutItem(4210))));
        when(tools.open(anyLong(), anyLong(), any())).thenThrow(new IllegalStateException("The tool is gone."));
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        hub.entryChanged(new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(id)));
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "entry"));
        assertThat(String.join("", emitter.frames())).contains("Your words.").doesNotContain("4210");
    }

    @Test
    void shouldSendASnapshotInsteadOfTheMissedEventsWhenAStreamFallsBehind() throws InterruptedException {
        emitter.holdSends();
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        assertThat(emitter.awaitHeld()).isTrue(); // The first snapshot is being written; nothing else goes out.

        List<UUID> entries = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        hub.entryChanged(new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, entries));
        verify(timeline, timeout(WAIT.toMillis()).times(2)).conversation(anyLong(), anyLong());
        emitter.release();

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "snapshot"));
        for (UUID entry : entries) {
            assertThat(emitter.frames()).noneMatch(frame -> frame.contains(entry.toString()));
        }
    }

    @Test
    void shouldDropAQueuedEventWhenRemovalCommitsBeforeTheWriterDrains() throws InterruptedException {
        when(timeline.scopeEpoch(WORKSPACE, ACCOUNT)).thenAnswer(call -> epoch.get());
        when(timeline.conversation(WORKSPACE, ACCOUNT))
                .thenAnswer(call -> new ConversationDTO(null, 0, epoch.get(), List.of(), List.of(), null, null, 0));
        emitter.holdSends();
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        assertThat(emitter.awaitHeld()).isTrue();

        UUID stale = UUID.randomUUID();
        hub.entryChanged(
                new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(stale)));
        verify(timeline, timeout(WAIT.toMillis())).liveEntry(WORKSPACE, ACCOUNT, stale);
        // The writer has not heard a scope notification.
        epoch.incrementAndGet();
        emitter.release();

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).hasSize(2));
        assertThat(emitter.names()).containsExactly("snapshot", "snapshot");
        assertThat(emitter.frames()).noneMatch(frame -> frame.contains(stale.toString()));
    }

    /**
     * A context change of the workspace: the stream drops the partial answer it read before the change and has not sent,
     * and starts over with a snapshot.
     */
    @Test
    void shouldSendNoPartialAnswerReadBeforeAContextChangeAfterIt() throws InterruptedException {
        UUID turnId = UUID.randomUUID();
        var kept = new AtomicBoolean(true);
        var turn = new ConversationTurnDTO(
                turnId,
                UUID.randomUUID(),
                null,
                "request",
                ConversationTurn.Status.RUNNING,
                null,
                1,
                0,
                ConversationTurn.Surface.APP,
                ConversationTurn.Phase.WORKING,
                ConversationTurn.MAX_ATTEMPTS,
                new ConversationTurnPartialDTO(
                        ConversationTurnPartialDTO.Activity.WRITING, null, "Writing", null, "Alex reviews it."),
                null,
                null,
                Instant.parse("2026-11-30T07:00:00Z"),
                null,
                0);
        when(timeline.liveTurn(WORKSPACE, ACCOUNT, turnId)).thenReturn(Optional.of(turn));
        when(timeline.keepsPartial(turn, WORKSPACE, ACCOUNT)).thenAnswer(call -> kept.get());
        emitter.holdSends();
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        assertThat(emitter.awaitHeld()).isTrue();

        hub.turnChanged(new ConversationLedgerEvents.TurnChanged(
                WORKSPACE,
                turn.conversationId(),
                ACCOUNT,
                turnId,
                ConversationTurn.Status.RUNNING,
                ConversationTurn.Surface.APP,
                1));
        verify(timeline, timeout(WAIT.toMillis())).liveTurn(WORKSPACE, ACCOUNT, turnId);
        // The notifications dropped the partial answer before the hub hears of the change.
        kept.set(false);
        hub.contextChanged(new ConversationLedgerEvents.ContextChanged(WORKSPACE));
        emitter.release();

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).hasSize(2));
        assertThat(emitter.names()).containsExactly("snapshot", "snapshot");
        assertThat(emitter.frames()).noneMatch(frame -> frame.contains("Alex reviews it."));
    }

    /**
     * #5795: a change of another account's conversations leaves this stream as it is. The hub's one reader thread reads
     * the change before the entry, so a change that reached this account would send its snapshot before the entry.
     */
    @Test
    void shouldSendNoSnapshotWhenOnlyAnotherAccountsContextChanges() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        hub.contextChanged(new ConversationLedgerEvents.ContextChanged(WORKSPACE, List.of(ACCOUNT + 1)));
        hub.entryChanged(new ConversationLedgerEvents.EntryChanged(
                WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(UUID.randomUUID())));

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "entry"));
    }

    @Test
    void shouldSendAnEntryCommittedWhileTheSnapshotIsReadAfterTheSnapshotWhenAStreamOpens() {
        UUID committed = UUID.randomUUID();
        when(timeline.conversation(anyLong(), anyLong())).thenAnswer(call -> {
            hub.entryChanged(new ConversationLedgerEvents.EntryChanged(
                    WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(committed)));
            return new ConversationDTO(null, 0, 0, List.of(), List.of(), null, null, 0);
        });

        hub.subscribe(WORKSPACE, ACCOUNT, emitter);

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "entry"));
        assertThat(emitter.frames()).anyMatch(frame -> frame.contains(committed.toString()));
    }

    @Test
    void shouldSendTheSnapshotFirstWhenAStreamReconnectsWithATurnChangeQueued() throws InterruptedException {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var turn = runningTurn(UUID.randomUUID(), UUID.randomUUID());
        when(timeline.conversation(WORKSPACE, ACCOUNT))
                .thenAnswer(call -> {
                    started.countDown();
                    release.await();
                    return new ConversationDTO(turn.conversationId(), 0, 0, List.of(), List.of(), null, null, 0);
                })
                .thenReturn(new ConversationDTO(turn.conversationId(), 1, 0, List.of(turn), List.of(), null, null, 0));
        when(timeline.liveTurn(WORKSPACE, ACCOUNT, turn.id())).thenReturn(Optional.of(turn));

        var reconnected = new RecordingEmitter();
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        try {
            assertThat(started.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            // The one reader must read the turn after the first snapshot and before the second.
            hub.turnChanged(new ConversationLedgerEvents.TurnChanged(
                    WORKSPACE,
                    turn.conversationId(),
                    ACCOUNT,
                    turn.id(),
                    turn.status(),
                    turn.surface(),
                    turn.attempt()));
            hub.subscribe(WORKSPACE, ACCOUNT, reconnected);
        } finally {
            release.countDown();
        }

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "turn"));
        await().atMost(WAIT).untilAsserted(() -> assertThat(reconnected.names()).contains("snapshot"));
        assertThat(reconnected.names()).containsExactly("snapshot");
        assertThat(reconnected.frames())
                .anyMatch(frame -> frame.contains(turn.id().toString()));
    }

    @Test
    void shouldReadNoChangeWhenItsDeveloperHasNoStreamOnThisServer() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        hub.entryChanged(new ConversationLedgerEvents.EntryChanged(
                WORKSPACE, UUID.randomUUID(), COLLEAGUE, List.of(UUID.randomUUID())));
        hub.turnChanged(new ConversationLedgerEvents.TurnChanged(
                WORKSPACE,
                UUID.randomUUID(),
                COLLEAGUE,
                UUID.randomUUID(),
                ConversationTurn.Status.QUEUED,
                ConversationTurn.Surface.APP,
                0));
        UUID own = UUID.randomUUID();
        hub.entryChanged(
                new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(own)));

        // One reader thread reads in order: the developer's own entry arrives after any read of the colleague's.
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "entry"));
        verify(timeline, never()).liveEntry(anyLong(), eq(COLLEAGUE), any());
        verify(timeline, never()).liveTurn(anyLong(), eq(COLLEAGUE), any());
        verify(owners, never()).ofJob(COLLEAGUE);
        verify(owners, atLeastOnce()).ofJob(ACCOUNT);
    }

    @Test
    void shouldCloseTheStreamWithoutTheChangeWhenTheAccountLeftTheWorkspace() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        current.set(false);
        hub.entryChanged(new ConversationLedgerEvents.EntryChanged(
                WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(UUID.randomUUID())));
        hub.heartbeat();

        await().atMost(WAIT).untilTrue(emitter.completed);
        assertThat(emitter.names()).containsExactly("snapshot");
        assertThat(emitter.frames()).doesNotContain(":ping");
    }

    /** B12: a frame read and queued while the account could read the place is not sent after a revocation. */
    @Test
    void shouldSendNoQueuedFrameAfterARevocationAndCloseTheStream() throws InterruptedException {
        emitter.holdSends();
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        assertThat(emitter.awaitHeld()).isTrue();

        UUID queued = UUID.randomUUID();
        hub.entryChanged(
                new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(queued)));
        verify(timeline, timeout(WAIT.toMillis())).liveEntry(WORKSPACE, ACCOUNT, queued);
        current.set(false);
        emitter.release();

        await().atMost(WAIT).untilTrue(emitter.completed);
        assertThat(emitter.names()).containsExactly("snapshot");
        assertThat(emitter.frames()).noneMatch(frame -> frame.contains(queued.toString()));
    }

    @Test
    void shouldCloseAQuietStreamOnItsNextHeartbeatAfterARevocation() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        current.set(false);
        hub.heartbeat();

        await().atMost(WAIT).untilTrue(emitter.completed);
        assertThat(emitter.frames()).doesNotContain(":ping");
    }

    @Test
    void shouldRefuseAStreamWithTheUniformNotFoundWhenTheAccountCannotReadThePlace() {
        current.set(false);

        assertThatThrownBy(() -> hub.subscribe(WORKSPACE, ACCOUNT, emitter))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(emitter.frames()).isEmpty();
    }

    /** A writer that holds an authority row for a moment, such as an item event, delays the frame and drops nothing. */
    @Test
    void shouldSendTheFrameOnTheSameStreamWhenAWriterReleasesTheRowSoon() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        busy.set(3);
        UUID entry = UUID.randomUUID();
        hub.entryChanged(
                new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(entry)));

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "entry"));
        assertThat(emitter.frames()).anyMatch(frame -> frame.contains(entry.toString()));
        assertThat(emitter.completed).isFalse();
        // The frame was sent: no busy answer failed it, so none counts toward the operators' alert.
        assertThat(onBusy).hasSize(3).containsOnly(MentorAuthorization.OnBusy.RETRY);
    }

    /** The last try finds the row free: the frame is sent, and no try failed it, so none counts as busy. */
    @Test
    void shouldSendTheFrameWhenTheWriterReleasesTheRowJustBeforeTheLastTry() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        busyUntilTheLastTry.set(true);
        UUID entry = UUID.randomUUID();
        hub.entryChanged(
                new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(entry)));

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "entry"));
        assertThat(emitter.completed).isFalse();
        assertThat(onBusy).isNotEmpty().containsOnly(MentorAuthorization.OnBusy.RETRY);
    }

    @Test
    void shouldCloseTheStreamWithoutTheFrameWhenAWriterHoldsTheRowPastTheLimit() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        busy.set(Integer.MAX_VALUE);
        UUID entry = UUID.randomUUID();
        hub.entryChanged(
                new ConversationLedgerEvents.EntryChanged(WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(entry)));

        await().atMost(WAIT).untilTrue(emitter.completed);
        assertThat(emitter.frames()).noneMatch(frame -> frame.contains(entry.toString()));
        assertFailsOnlyOnItsLastTry();
    }

    @Test
    void shouldAnswerTryAgainWhenAWriterHoldsTheRowPastTheLimitAsAStreamOpens() {
        busy.set(Integer.MAX_VALUE);

        assertThatThrownBy(() -> hub.subscribe(WORKSPACE, ACCOUNT, emitter))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertFailsOnlyOnItsLastTry();
    }

    /** A frame that gives up fails on its last try only, so it counts one busy answer toward the operators' alert. */
    private void assertFailsOnlyOnItsLastTry() {
        assertThat(onBusy).hasSizeGreaterThan(1);
        assertThat(onBusy.subList(0, onBusy.size() - 1)).containsOnly(MentorAuthorization.OnBusy.RETRY);
        assertThat(onBusy.getLast()).isEqualTo(MentorAuthorization.OnBusy.FAIL_WORK);
    }

    /** A frame outside the history's scope, such as a read marker, waits out a short write as a history frame does. */
    @Test
    void shouldSendTheReadMarkerOnTheSameStreamWhenAWriterReleasesTheRowSoon() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        busy.set(3);
        hub.readChanged(new ConversationLedgerEvents.ReadChanged(
                WORKSPACE, UUID.randomUUID(), ACCOUNT, Instant.parse("2026-10-08T07:05:00Z")));

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot", "read"));
        assertThat(emitter.completed).isFalse();
        assertThat(onBusy).hasSize(3).containsOnly(MentorAuthorization.OnBusy.RETRY);
    }

    @Test
    void shouldCloseTheStreamWithoutThePingWhenAWriterHoldsTheRowPastTheLimit() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        busy.set(Integer.MAX_VALUE);
        hub.heartbeat();

        await().atMost(WAIT).untilTrue(emitter.completed);
        assertThat(emitter.frames()).doesNotContain(":ping");
        assertFailsOnlyOnItsLastTry();
    }

    @Test
    void shouldKeepAQuietStreamOpenWithACommentWhenTheHeartbeatRuns() {
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));

        hub.heartbeat();

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.frames()).contains(":ping"));
        assertThat(emitter.names()).containsExactly("snapshot");
    }

    private static ConversationTurnDTO runningTurn(UUID conversationId, UUID turnId) {
        return new ConversationTurnDTO(
                turnId,
                conversationId,
                null,
                "request",
                ConversationTurn.Status.RUNNING,
                null,
                1,
                0,
                ConversationTurn.Surface.APP,
                ConversationTurn.Phase.WORKING,
                ConversationTurn.MAX_ATTEMPTS,
                null,
                null,
                null,
                Instant.parse("2026-11-30T07:00:00Z"),
                null,
                0);
    }

    @Test
    void shouldReconnectWithTheCompletedAnswerWhenTheCatchUpReadFails() {
        UUID conversationId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID turnId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        Instant previousAnswerAt = Instant.parse("2026-11-30T06:59:00Z");
        Instant lastAnswerAt = Instant.parse("2026-11-30T07:01:00Z");
        var runningTurn = runningTurn(conversationId, turnId);
        var authoritative = new AtomicReference<>(
                new ConversationDTO(conversationId, 1, 0, List.of(runningTurn), List.of(), previousAnswerAt, null, 0));
        var failNextRead = new AtomicBoolean();
        String privateFailureText = "private-conversation-canary@example.test";
        var readFailure = new DataAccessResourceFailureException(privateFailureText);
        when(timeline.conversation(WORKSPACE, ACCOUNT)).thenAnswer(call -> {
            if (failNextRead.getAndSet(false)) {
                throw readFailure;
            }
            return authoritative.get();
        });

        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.names()).containsExactly("snapshot"));
        assertThat(emitter.frames()).anyMatch(frame -> frame.contains(turnId.toString()));

        Logger logger = (Logger) LoggerFactory.getLogger(ConversationLiveHub.class);
        Level previous = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>() {
            @Override
            protected void append(ILoggingEvent event) {
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        appender.start();
        logger.addAppender(appender);
        try {
            logger.setLevel(Level.WARN);
            authoritative.set(new ConversationDTO(conversationId, 2, 0, List.of(), List.of(), lastAnswerAt, null, 0));
            failNextRead.set(true);
            hub.resync();

            await().alias("the catch-up read closes the stream").atMost(WAIT).untilTrue(emitter.completed);
            hub.heartbeat();

            assertThat(emitter.names()).containsExactly("snapshot");
            assertThat(emitter.frames()).doesNotContain(":ping");
            assertThat(emitter.retryTime()).isBetween(1_500L, 2_000L);
            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain(privateFailureText);
                assertThat(event.getMDCPropertyMap()).containsEntry("workspace.id", Long.toString(WORKSPACE));
                assertThat(event.getThrowableProxy()).isNull();
            });
        } finally {
            logger.setLevel(previous);
            logger.detachAppender(appender);
            appender.stop();
        }

        var reconnected = new RecordingEmitter();
        hub.subscribe(WORKSPACE, ACCOUNT, reconnected);
        await().atMost(WAIT).untilAsserted(() -> assertThat(reconnected.names()).containsExactly("snapshot"));
        var snapshot = mapper.readValue(reconnected.frames().get(1).substring("data:".length()), ConversationDTO.class);
        assertThat(snapshot.lastAnswerAt()).isEqualTo(lastAnswerAt);
        assertThat(snapshot.activeTurns()).isEmpty();
        verify(timeline, times(3)).conversation(WORKSPACE, ACCOUNT);
        verifyNoMoreInteractions(timeline);
    }

    @Test
    void shouldIncreaseTheRetryTimeUntilASnapshotSucceeds() {
        var failure = new DataAccessResourceFailureException("The read is unavailable.");
        when(timeline.conversation(WORKSPACE, ACCOUNT))
                .thenThrow(failure)
                .thenThrow(failure)
                .thenReturn(new ConversationDTO(null, 0, 0, List.of(), List.of(), null, null, 0))
                .thenThrow(failure);

        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        await().atMost(WAIT).untilTrue(emitter.completed);
        assertThat(emitter.retryTime()).isBetween(1_500L, 2_000L);

        var second = new RecordingEmitter();
        hub.subscribe(WORKSPACE, ACCOUNT, second);
        await().atMost(WAIT).untilTrue(second.completed);
        assertThat(second.retryTime()).isBetween(3_000L, 4_000L);
        verify(authorization, never()).recheck(eq(STAMP), any());

        var recovered = new RecordingEmitter();
        hub.subscribe(WORKSPACE, ACCOUNT, recovered);
        await().atMost(WAIT).untilAsserted(() -> assertThat(recovered.names()).containsExactly("snapshot"));

        var afterRecovery = new RecordingEmitter();
        hub.subscribe(WORKSPACE, ACCOUNT, afterRecovery);
        await().atMost(WAIT).untilTrue(afterRecovery.completed);
        assertThat(afterRecovery.retryTime()).isBetween(1_500L, 2_000L);
        assertThat(meters.get(AgentMetrics.CONVERSATION_LIVE_READ_FAILURES)
                        .counter()
                        .count())
                .isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCloseBothStreamsWhenAChangeReadFails(boolean turnChange) {
        UUID changeId = UUID.randomUUID();
        var failure = new DataAccessResourceFailureException("The read is unavailable.");
        when(timeline.liveTurn(WORKSPACE, ACCOUNT, changeId)).thenThrow(failure);
        when(timeline.liveEntry(WORKSPACE, ACCOUNT, changeId)).thenThrow(failure);
        var second = new RecordingEmitter();
        hub.subscribe(WORKSPACE, ACCOUNT, emitter);
        hub.subscribe(WORKSPACE, ACCOUNT, second);
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(emitter.names()).containsExactly("snapshot");
            assertThat(second.names()).containsExactly("snapshot");
        });

        if (turnChange) {
            hub.turnChanged(new ConversationLedgerEvents.TurnChanged(
                    WORKSPACE,
                    UUID.randomUUID(),
                    ACCOUNT,
                    changeId,
                    ConversationTurn.Status.RUNNING,
                    ConversationTurn.Surface.APP,
                    0));
        } else {
            hub.entryChanged(new ConversationLedgerEvents.EntryChanged(
                    WORKSPACE, UUID.randomUUID(), ACCOUNT, List.of(changeId)));
        }

        await().atMost(WAIT).untilTrue(emitter.completed);
        await().atMost(WAIT).untilTrue(second.completed);
        assertThat(emitter.retryTime()).isBetween(1_500L, 2_000L).isEqualTo(second.retryTime());
        assertThat(meters.get(AgentMetrics.CONVERSATION_LIVE_READ_FAILURES)
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldCloseTheStreamWithoutLoggingPrivateFailureTextWhenSendingFails() {
        Logger logger = (Logger) LoggerFactory.getLogger(ConversationLiveHub.class);
        Level previous = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            logger.setLevel(Level.DEBUG);
            emitter.failSends(new IOException("private-conversation-canary@example.test"));

            hub.subscribe(WORKSPACE, ACCOUNT, emitter);

            await().atMost(WAIT).untilTrue(emitter.completed);
            assertThat(emitter.frames()).isEmpty();
            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
                assertThat(event.getFormattedMessage())
                        .isEqualTo("Hephaestus live stream closed while sending: IOException")
                        .doesNotContain("private-conversation-canary");
            });
        } finally {
            logger.setLevel(previous);
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void shouldEndEveryStreamBeforeTheWebServerDrainsWhenTheContextCloses() {
        boolean ended = WebServerDrainProbe.heldWhenTheWebServerDrains(
                ConversationLiveHub.class,
                hub,
                () -> hub.subscribe(WORKSPACE, ACCOUNT, emitter),
                emitter.completed::get);

        assertThat(ended).isTrue();
    }

    @Test
    void shouldKeepAcceptingStreamsWhenAChildContextCloses() {
        try (GenericApplicationContext parent = new GenericApplicationContext()) {
            // Event listeners on, as in the application: a closing child publishes its ContextClosedEvent here too.
            AnnotationConfigUtils.registerAnnotationConfigProcessors(parent);
            parent.registerBean(ConversationLiveHub.class, () -> hub);
            parent.refresh();
            GenericApplicationContext child = new GenericApplicationContext();
            child.setParent(parent);
            child.refresh();

            child.close();

            assertThatCode(() -> hub.subscribe(WORKSPACE, ACCOUNT, emitter)).doesNotThrowAnyException();
        }
    }

    @Test
    void shouldRefuseANewStreamWhenTheServerIsClosing() {
        hub.shutdown();

        assertThatThrownBy(() -> hub.subscribe(WORKSPACE, ACCOUNT, emitter))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    /** Records what the hub writes; it can hold the writer inside its first send. */
    private static final class RecordingEmitter extends SseEmitter {

        private final List<String> frames = new ArrayList<>();
        private final CountDownLatch held = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private volatile boolean holding;
        private volatile @Nullable IOException sendFailure;

        void failSends(IOException failure) {
            sendFailure = failure;
        }

        void holdSends() {
            holding = true;
        }

        boolean awaitHeld() throws InterruptedException {
            return held.await(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        void release() {
            released.countDown();
        }

        @Override
        public void send(Set<DataWithMediaType> data) throws IOException {
            IOException failure = sendFailure;
            if (failure != null) {
                throw failure;
            }
            if (holding) {
                held.countDown();
                try {
                    released.await(WAIT.toSeconds(), TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            StringBuilder wire = new StringBuilder();
            data.forEach(part -> wire.append(part.getData()));
            synchronized (frames) {
                frames.addAll(List.of(wire.toString().split("\n")));
            }
        }

        final AtomicBoolean completed = new AtomicBoolean();

        @Override
        public void complete() {
            completed.set(true);
        }

        List<String> frames() {
            synchronized (frames) {
                return List.copyOf(frames);
            }
        }

        List<String> names() {
            return frames().stream()
                    .filter(frame -> frame.startsWith("event:"))
                    .map(frame -> frame.substring("event:".length()))
                    .toList();
        }

        long retryTime() {
            return frames().stream()
                    .filter(frame -> frame.startsWith("retry:"))
                    .mapToLong(frame -> Long.parseLong(frame.substring("retry:".length())))
                    .findFirst()
                    .orElseThrow();
        }
    }
}
