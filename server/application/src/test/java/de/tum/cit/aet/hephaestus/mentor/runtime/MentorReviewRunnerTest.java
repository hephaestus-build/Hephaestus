package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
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
 * The team runner shares its slots between reviews and questions.
 */
@Tag("unit")
class MentorReviewRunnerTest {
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MentorTeamAttempts teamAttempts = mock(MentorTeamAttempts.class);
    private final TeamReviewWork teamWork = mock(TeamReviewWork.class);
    private final TeamQuestionWork questionWork = mock(TeamQuestionWork.class);
    private final MentorReviewRunner runner =
            new MentorReviewRunner(new MentorReviewProperties(true), meters, teamAttempts, teamWork, questionWork);

    @AfterEach
    void stop() {
        runner.stop();
        meters.close();
    }

    @Test
    void shouldReturnAtOnceAndRunAtMostTheSlotsWhileACallStalls() throws Exception {
        var stalled = heldClaim();
        var started = new CountDownLatch(MentorReviewRunner.SLOTS);
        var teams = IntStream.range(0, MentorReviewRunner.SLOTS + 1)
                .mapToObj(index -> new ReviewScope.Team(1L, UUID.randomUUID()))
                .toList();
        when(teamAttempts.teams(any(), anyInt())).thenReturn(teams);
        when(teamAttempts.claim(any(), eq(WorkClass.BACKGROUND), eq(1), any())).thenAnswer(call -> {
            started.countDown();
            return stalled.join();
        });
        try {
            long before = System.nanoTime();
            runner.tick();
            runner.tick();
            assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(2));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            for (var team : teams.subList(0, MentorReviewRunner.SLOTS)) {
                verify(teamAttempts).claim(eq(team), eq(WorkClass.BACKGROUND), eq(1), any());
            }
            verify(teamAttempts, never()).claim(eq(teams.getLast()), any(), anyInt(), any());
        } finally {
            stalled.complete(List.of());
        }
    }

    @Test
    void shouldResumeTheRoundAfterAListingErrorAndThenStartAnotherRound() throws Exception {
        var teams = IntStream.rangeClosed(1, MentorReviewRunner.SLOTS + 1)
                .mapToObj(index -> new ReviewScope.Team(index, UUID.randomUUID()))
                .toList();
        var next = teams.getLast();
        var question = teamLease(next);
        when(teamAttempts.teams(null, MentorReviewPass.OWNERS_PER_PAGE)).thenReturn(teams);
        when(teamAttempts.teams(teams.get(MentorReviewRunner.SLOTS - 1), MentorReviewPass.OWNERS_PER_PAGE))
                .thenThrow(new IllegalStateException("listing"))
                .thenReturn(List.of(next));
        when(teamAttempts.claim(next, WorkClass.INTERACTIVE, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(question));

        // Keep the first four empty claims in flight until the scheduler has filled all slots.
        var release = heldClaim();
        var workers = new ConcurrentLinkedQueue<Thread>();
        when(teamAttempts.claim(any(), eq(WorkClass.BACKGROUND), eq(1), any())).thenAnswer(call -> {
            workers.add(Thread.currentThread());
            return release.join();
        });
        runner.tick();
        release.complete(List.of());
        await().atMost(Duration.ofSeconds(5)).until(() -> workers.size() == MentorReviewRunner.SLOTS);
        for (var worker : workers) {
            assertThat(worker.join(Duration.ofSeconds(5))).isTrue();
        }

        runner.tick();
        verifyNoInteractions(questionWork);
        runner.tick();
        verify(questionWork, timeout(5_000)).run(question);
        runner.tick();
        verify(teamAttempts, timeout(5_000).times(2))
                .claim(teams.getFirst(), WorkClass.INTERACTIVE, 1, MentorReviewRunner.LEASE);
    }

    @Test
    void shouldAnswerATeamsQuestionBeforeItsReviewInTheTeamsSlot() {
        var team = new ReviewScope.Team(1L, UUID.randomUUID());
        when(teamAttempts.teams(any(), anyInt())).thenReturn(List.of(team));
        var question = teamLease(team);
        var review = teamLease(team);
        when(teamAttempts.claim(team, WorkClass.INTERACTIVE, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(question));
        when(teamAttempts.claim(team, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(review));

        runner.tick();

        verify(teamWork, timeout(5_000)).run(review);
        var order = inOrder(questionWork, teamWork);
        order.verify(questionWork).run(question);
        order.verify(teamWork).run(review);
    }

    @Test
    void shouldCountAFailedListingAndTryAgainOnTheNextTick() {
        var team = new ReviewScope.Team(1L, UUID.randomUUID());
        when(teamAttempts.teams(any(), anyInt()))
                .thenThrow(new IllegalStateException("listing"))
                .thenReturn(List.of(team));
        var claimed = teamLease(team);
        when(teamAttempts.claim(team, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(claimed));

        runner.tick();
        runner.tick();

        verify(teamWork, timeout(5_000)).run(claimed);
        assertThat(meters.find(MentorMetrics.REVIEW_PASS_FAILURES)
                        .tag("step", "run")
                        .counters())
                .singleElement()
                .satisfies(counter -> assertThat(counter.count()).isEqualTo(1.0));
    }

    @Test
    void shouldStartNothingWhileTheReviewsAreOff() {
        var off =
                new MentorReviewRunner(new MentorReviewProperties(false), meters, teamAttempts, teamWork, questionWork);
        try {
            off.tick();
            verifyNoInteractions(teamAttempts, teamWork, questionWork);
        } finally {
            off.stop();
        }
    }

    /** Each listed team gets at most one claimed attempt, on its own thread; one team's failure does not stop the next. */
    @Test
    void shouldRunOneClaimedReviewPerTeamAndGoOnWhenOneTeamsWorkFails() {
        var first = new ReviewScope.Team(1L, UUID.randomUUID());
        var second = new ReviewScope.Team(1L, UUID.randomUUID());
        when(teamAttempts.teams(any(), anyInt())).thenReturn(List.of(first, second));
        var failing = teamLease(first);
        var running = teamLease(second);
        when(teamAttempts.claim(first, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(failing));
        when(teamAttempts.claim(second, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(running));
        when(teamWork.run(failing)).thenThrow(new IllegalStateException("work"));

        runner.tick();

        verify(teamWork, timeout(5_000)).run(failing);
        verify(teamWork, timeout(5_000)).run(running);
    }

    /** A failed team attempt logs its failure's class and stack; a model reply quoted in its message stays out. */
    @Test
    void shouldLogAFailedTeamAttemptWithoutItsMessage() {
        var team = new ReviewScope.Team(1L, UUID.randomUUID());
        when(teamAttempts.teams(any(), anyInt())).thenReturn(List.of(team));
        var lease = teamLease(team);
        when(teamAttempts.claim(team, WorkClass.BACKGROUND, 1, MentorReviewRunner.LEASE))
                .thenReturn(List.of(lease));
        var failure = new IllegalStateException("reply: private work text", new RuntimeException("cause text"));
        when(teamWork.run(lease)).thenThrow(failure);
        var logger = (Logger) LoggerFactory.getLogger(MentorReviewRunner.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            runner.tick();

            var logged = await().atMost(Duration.ofSeconds(5))
                    .until(
                            () -> logged(appender).stream()
                                    .filter(event -> event.getMessage().contains("failed for one team"))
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
    private static CompletableFuture<List<TeamAttemptLease>> heldClaim() {
        return new CompletableFuture<List<TeamAttemptLease>>().completeOnTimeout(List.of(), 10, TimeUnit.SECONDS);
    }

    private static TeamAttemptLease teamLease(ReviewScope.Team team) {
        return new TeamAttemptLease(
                team,
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                WorkClass.BACKGROUND,
                1,
                UUID.randomUUID(),
                Instant.now());
    }
}
