package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * The board runner shares its slots between reviews and questions.
 */
@Tag("unit")
class MentorReviewRunnerTest {
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MentorBoardAttempts boardAttempts = mock(MentorBoardAttempts.class);
    private final BoardReviewWork boardWork = mock(BoardReviewWork.class);
    private final MentorReviewRunner runner = new MentorReviewRunner(
            new MentorReviewProperties(true), new MentorCounts(meters), boardAttempts, boardWork);

    @AfterEach
    void stop() {
        runner.stop();
        meters.close();
    }

    @Test
    void shouldReturnAtOnceAndRunAtMostTheSlotsWhileACallStalls() throws Exception {
        var stalled = heldClaim();
        var started = new CountDownLatch(MentorReviewRunner.SLOTS);
        var boards = IntStream.range(0, MentorReviewRunner.SLOTS + 1)
                .mapToObj(index -> new ReviewScope.Board(1L, index + 1))
                .toList();
        when(boardAttempts.boards(any(), anyInt())).thenReturn(boards);
        when(boardAttempts.claim(any(), eq(WorkClass.BACKGROUND), eq(1), any())).thenAnswer(call -> {
            started.countDown();
            return stalled.join();
        });
        try {
            long before = System.nanoTime();
            runner.tick();
            runner.tick();
            assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(2));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            for (var board : boards.subList(0, MentorReviewRunner.SLOTS)) {
                verify(boardAttempts).claim(eq(board), eq(WorkClass.BACKGROUND), eq(1), any());
            }
            verify(boardAttempts, never()).claim(eq(boards.getLast()), any(), anyInt(), any());
        } finally {
            stalled.complete(List.of());
        }
    }

    @Test
    void shouldResumeTheRoundAfterAListingErrorAndThenStartAnotherRound() throws Exception {
        var boards = IntStream.rangeClosed(1, MentorReviewRunner.SLOTS + 1)
                .mapToObj(index -> new ReviewScope.Board(index, index))
                .toList();
        var next = boards.getLast();
        var review = boardLease(next);
        when(boardAttempts.boards(null, MentorReviewPass.OWNERS_PER_PAGE)).thenReturn(boards);
        when(boardAttempts.boards(boards.get(MentorReviewRunner.SLOTS - 1), MentorReviewPass.OWNERS_PER_PAGE))
                .thenThrow(new IllegalStateException("listing"))
                .thenReturn(List.of(next));

        // Keep the first four empty claims in flight until the scheduler has filled all slots.
        var release = heldClaim();
        var workers = new ConcurrentLinkedQueue<Thread>();
        when(boardAttempts.claim(any(), eq(WorkClass.BACKGROUND), eq(1), any())).thenAnswer(call -> {
            workers.add(Thread.currentThread());
            var empty = release.join();
            return call.getArgument(0).equals(next) ? List.of(review) : empty;
        });
        runner.tick();
        release.complete(List.of());
        await().atMost(Duration.ofSeconds(5)).until(() -> workers.size() == MentorReviewRunner.SLOTS);
        for (var worker : workers) {
            assertThat(worker.join(Duration.ofSeconds(5))).isTrue();
        }

        runner.tick();
        verifyNoInteractions(boardWork);
        runner.tick();
        verify(boardWork, timeout(5_000)).run(review);
        runner.tick();
        verify(boardAttempts, timeout(5_000).times(2))
                .claim(boards.getFirst(), WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE);
    }

    @Test
    void shouldCountAFailedListingAndTryAgainOnTheNextTick() {
        var board = new ReviewScope.Board(1L, 1L);
        when(boardAttempts.boards(any(), anyInt()))
                .thenThrow(new IllegalStateException("listing"))
                .thenReturn(List.of(board));
        var claimed = boardLease(board);
        when(boardAttempts.claim(board, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(claimed));

        runner.tick();
        runner.tick();

        verify(boardWork, timeout(5_000)).run(claimed);
        assertThat(meters.find(MentorMetrics.REVIEW_PASS_FAILURES)
                        .tag("step", "run")
                        .counters())
                .singleElement()
                .satisfies(counter -> assertThat(counter.count()).isEqualTo(1.0));
    }

    @Test
    void shouldStartNothingWhileTheReviewsAreOff() {
        var off = new MentorReviewRunner(
                new MentorReviewProperties(false), new MentorCounts(meters), boardAttempts, boardWork);
        try {
            off.tick();
            verifyNoInteractions(boardAttempts, boardWork);
        } finally {
            off.stop();
        }
    }

    /** Each listed board gets at most one claimed attempt, on its own thread; one board's failure does not stop the next. */
    @Test
    void shouldRunOneClaimedReviewPerBoardAndGoOnWhenOneBoardsWorkFails() {
        var first = new ReviewScope.Board(1L, 1L);
        var second = new ReviewScope.Board(1L, 2L);
        when(boardAttempts.boards(any(), anyInt())).thenReturn(List.of(first, second));
        var failing = boardLease(first);
        var running = boardLease(second);
        when(boardAttempts.claim(first, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(failing));
        when(boardAttempts.claim(second, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(running));
        when(boardWork.run(failing)).thenThrow(new IllegalStateException("work"));

        runner.tick();

        verify(boardWork, timeout(5_000)).run(failing);
        verify(boardWork, timeout(5_000)).run(running);
    }

    /** A failed board attempt logs its failure's class and stack; a model reply quoted in its message stays out. */
    @Test
    void shouldLogAFailedBoardAttemptWithoutItsMessage() {
        var board = new ReviewScope.Board(1L, 1L);
        when(boardAttempts.boards(any(), anyInt())).thenReturn(List.of(board));
        var lease = boardLease(board);
        when(boardAttempts.claim(board, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(lease));
        var failure = new IllegalStateException("reply: private work text", new RuntimeException("cause text"));
        when(boardWork.run(lease)).thenThrow(failure);
        var logger = (Logger) LoggerFactory.getLogger(MentorReviewRunner.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            runner.tick();

            var logged = await().atMost(Duration.ofSeconds(5))
                    .until(
                            () -> logged(appender).stream()
                                    .filter(event -> event.getMessage().contains("failed for one board"))
                                    .findFirst(),
                            Optional::isPresent)
                    .orElseThrow();
            assertThat(logged.getLevel()).isEqualTo(Level.WARN);
            var thrown = Objects.requireNonNull(logged.getThrowableProxy());
            assertThat(thrown.getMessage()).isEqualTo(IllegalStateException.class.getName());
            assertThat(thrown.getCause()).isNull();
            assertThat(thrown.getStackTraceElementProxyArray()).hasSameSizeAs(failure.getStackTrace());
        } finally {
            logger.detachAppender(appender);
        }
    }

    /** A copy of what the appender holds. Logback appends under the appender's lock, so the copy takes it too. */
    private static List<ILoggingEvent> logged(ListAppender<ILoggingEvent> appender) {
        synchronized (appender) {
            return List.copyOf(appender.list);
        }
    }

    /**
     * An empty claim that a test holds back, for 10 seconds at most. {@code join} ignores an interrupt: a worker can
     * still run when {@link #stop()} interrupts it, and Awaitility would report its exception in the next test.
     */
    private static CompletableFuture<List<BoardAttemptLease>> heldClaim() {
        return new CompletableFuture<List<BoardAttemptLease>>().completeOnTimeout(List.of(), 10, TimeUnit.SECONDS);
    }

    private static BoardAttemptLease boardLease(ReviewScope.Board board) {
        return new BoardAttemptLease(
                board,
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                WorkClass.BACKGROUND,
                1,
                UUID.randomUUID(),
                Instant.now());
    }
}
