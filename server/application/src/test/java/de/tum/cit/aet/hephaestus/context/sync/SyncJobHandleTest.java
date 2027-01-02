package de.tum.cit.aet.hephaestus.context.sync;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * The write-throttle contract: over-calling is free, nothing buffered is lost, and the last update
 * before a quiet period still lands. The throttle window is driven by an injected {@link MutableClock}
 * that the tests advance explicitly, so timing is deterministic and no test sleeps real wall-clock time.
 */
class SyncJobHandleTest extends BaseUnitTest {

    private static final long JOB_ID = 42L;

    /** Exactly the throttle window: {@code elapsed == interval} already satisfies the {@code >=} due-check. */
    private static final Duration THROTTLE_WINDOW = Duration.ofSeconds(SyncJobHandle.MIN_WRITE_INTERVAL_SECONDS);

    private final MutableClock clock = MutableClock.atFixedInstant();

    /** Captures what actually reached the "database". */
    private static final class RecordingWriter implements SyncJobHandle.ProgressWriter {

        private final List<Map<String, Object>> writes = new ArrayList<>();
        private final List<UUID> holds = new ArrayList<>();
        private final List<Integer> processed = new ArrayList<>();

        @Override
        public void writeProgress(
                long jobId,
                UUID hold,
                @Nullable Integer itemsProcessed,
                @Nullable Integer itemsTotal,
                Map<String, Object> progressDetail) {
            holds.add(hold);
            processed.add(itemsProcessed);
            writes.add(progressDetail);
        }

        int writeCount() {
            return writes.size();
        }
    }

    private SyncJobHandle newHandle(RecordingWriter writer) {
        return newHandle(writer, UUID.randomUUID());
    }

    private SyncJobHandle newHandle(RecordingWriter writer, UUID hold) {
        var handle = new SyncJobHandle(JOB_ID, 1L, writer, clock);
        handle.claimed(hold, null, false);
        return handle;
    }

    private static SyncProgress progress(String step) {
        return SyncProgress.of(SyncPhase.ISSUES, step);
    }

    @Test
    void stopsHere_withoutARequestSkipsNothingAndReportsNothing() {
        SyncJobHandle handle = newHandle(new RecordingWriter());

        assertThat(handle.stopsHere()).isFalse();
        assertThat(handle.cancelledReported()).isFalse();
    }

    @Test
    void stopsHere_recordsARequestedCancelAsObservedAndStaysStopped() {
        SyncJobHandle handle = newHandle(new RecordingWriter());

        handle.refreshCancellation(true);

        assertThat(handle.stopsHere()).isTrue();
        assertThat(handle.cancelledReported()).isTrue();
        assertThat(handle.stopsHere()).isTrue();
    }

    @Test
    void aRequestNoCheckpointSawIsNeverReported() {
        SyncJobHandle handle = newHandle(new RecordingWriter());

        handle.refreshCancellation(true);

        assertThat(handle.isCancellationRequested()).isTrue();
        assertThat(handle.cancelledReported()).isFalse();
    }

    @Test
    void firstProgressCall_writesImmediately() {
        RecordingWriter writer = new RecordingWriter();
        SyncJobHandle handle = newHandle(writer);

        handle.progress(1, 10, progress("first"));

        assertThat(writer.writeCount()).isEqualTo(1);
    }

    @Test
    void burstOfCallsWithinTheInterval_writesOnceButKeepsTheLatestValue() {
        RecordingWriter writer = new RecordingWriter();
        SyncJobHandle handle = newHandle(writer);

        // A runner reporting every page without the clock advancing must be free.
        for (int i = 1; i <= 50; i++) {
            handle.progress(i, 50, progress("page " + i));
        }

        assertThat(writer.writeCount()).isEqualTo(1);
        // Suppressed does not mean discarded — the newest state is buffered and readable.
        assertThat(handle.currentItemsProcessed()).isEqualTo(50);
        assertThat(handle.currentProgressDetail()).containsEntry(SyncProgress.KEY_CURRENT_STEP, "page 50");
    }

    /** A server can lose a job and take it again while the first body still ends. */
    @Test
    void shouldFlushEachUpdateUnderTheClaimThatReportedIt() {
        RecordingWriter writer = new RecordingWriter();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        SyncJobHandle earlier = newHandle(writer, first);
        earlier.progress(1, 10, progress("first"));
        earlier.progress(2, 10, progress("buffered"));
        newHandle(writer, second).progress(1, 10, progress("again"));

        clock.advance(THROTTLE_WINDOW);
        earlier.flushIfDue();

        assertThat(writer.holds).containsExactly(first, second, first);
    }

    @Test
    void flushIfDue_isANoOpWhenNothingWasSuppressed() {
        RecordingWriter writer = new RecordingWriter();
        SyncJobHandle handle = newHandle(writer);
        handle.progress(1, 10, progress("first"));

        boolean flushed = handle.flushIfDue();

        assertThat(flushed).isFalse();
        assertThat(writer.writeCount()).isEqualTo(1);
    }

    @Test
    void flushIfDue_isANoOpOnAFreshHandleThatNeverReported() {
        RecordingWriter writer = new RecordingWriter();
        SyncJobHandle handle = newHandle(writer);

        assertThat(handle.flushIfDue()).isFalse();
        assertThat(writer.writeCount()).isZero();
    }

    /**
     * The trailing edge: a suppressed update followed by a long quiet period must not sit in memory
     * until the next call.
     */
    @Test
    void suppressedUpdate_isFlushedOnceTheIntervalElapses() {
        RecordingWriter writer = new RecordingWriter();
        SyncJobHandle handle = newHandle(writer);

        handle.progress(1, 10, progress("written"));
        handle.progress(2, 10, progress("suppressed — the last word before a quiet period"));
        assertThat(writer.writeCount()).isEqualTo(1);

        // Too soon: the throttle still owns the budget.
        assertThat(handle.flushIfDue()).isFalse();
        assertThat(writer.writeCount()).isEqualTo(1);

        clock.advance(THROTTLE_WINDOW);

        assertThat(handle.flushIfDue()).isTrue();
        assertThat(writer.writeCount()).isEqualTo(2);
        assertThat(writer.processed.get(1)).isEqualTo(2);
        assertThat(writer.writes.get(1))
                .containsEntry(SyncProgress.KEY_CURRENT_STEP, "suppressed — the last word before a quiet period");
    }

    @Test
    void flushIfDue_writesAtMostOncePerSuppressedUpdate() {
        RecordingWriter writer = new RecordingWriter();
        SyncJobHandle handle = newHandle(writer);

        handle.progress(1, 10, progress("written"));
        handle.progress(2, 10, progress("suppressed"));
        clock.advance(THROTTLE_WINDOW);

        assertThat(handle.flushIfDue()).isTrue();
        // The sweep runs every second against every active handle; a flushed handle with no new
        // progress must not keep re-writing the same row.
        assertThat(handle.flushIfDue()).isFalse();
        assertThat(writer.writeCount()).isEqualTo(2);
    }

    @Test
    void progressAfterTheIntervalElapses_writesDirectlyWithoutNeedingASweep() {
        RecordingWriter writer = new RecordingWriter();
        SyncJobHandle handle = newHandle(writer);

        handle.progress(1, 10, progress("first"));
        clock.advance(THROTTLE_WINDOW);
        handle.progress(2, 10, progress("second"));

        assertThat(writer.writeCount()).isEqualTo(2);
        assertThat(handle.flushIfDue()).isFalse();
    }

    @Test
    void progressDetail_isFlattenedToTheSharedWireKeys() {
        RecordingWriter writer = new RecordingWriter();
        SyncJobHandle handle = newHandle(writer);

        handle.progress(3, 7, SyncProgress.ofResource(SyncPhase.PULL_REQUESTS, "step text", "owner/repo", 3, 7));

        assertThat(writer.writes.getFirst())
                .containsOnly(
                        Map.entry(SyncProgress.KEY_PHASE, "pullRequests"),
                        Map.entry(SyncProgress.KEY_CURRENT_STEP, "step text"),
                        Map.entry(SyncProgress.KEY_CURRENT_REPOSITORY, "owner/repo"),
                        Map.entry(SyncProgress.KEY_UNITS_COMPLETED, 3),
                        Map.entry(SyncProgress.KEY_UNITS_TOTAL, 7));
    }
}
