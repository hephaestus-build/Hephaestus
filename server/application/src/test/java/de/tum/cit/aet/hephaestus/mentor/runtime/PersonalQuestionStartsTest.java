package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Which accounts a start takes, and what one account's run does. The claim's limits are the integration test's. */
class PersonalQuestionStartsTest extends BaseUnitTest {
    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final MentorAttemptRepository due = mock(MentorAttemptRepository.class);
    private final PersonalQuestionHandler handler = mock(PersonalQuestionHandler.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final PersonalQuestionStarts questions = new PersonalQuestionStarts(attempts, due, handler, meters);

    @AfterEach
    void tearDown() {
        questions.stop();
    }

    @Test
    void shouldEndOverdueQuestionsBeforeItAnswersTheNextOne() {
        var lease = mock(AttemptLease.class);
        when(attempts.claim(
                        7,
                        MentorRequest.Kind.MESSAGE,
                        MentorAttempt.WorkClass.INTERACTIVE,
                        1,
                        PersonalQuestionStarts.LEASE))
                .thenReturn(List.of(lease));

        questions.answer(7);

        var order = inOrder(attempts, handler);
        order.verify(attempts).control(eq(7L), eq(MentorRequest.Kind.MESSAGE), anyInt());
        order.verify(handler).run(lease);
    }

    @Test
    void shouldStartNoMoreThanTwoRunsOfOneAccountAtOnce() throws Exception {
        var release = new CountDownLatch(1);
        when(due.questionsDue(anyInt())).thenReturn(List.of(7L));
        when(attempts.control(anyLong(), any(), anyInt())).thenAnswer(call -> {
            release.await();
            return 0;
        });

        questions.start();
        questions.start();
        questions.start();
        verify(attempts, timeout(10_000).times(2)).control(eq(7L), any(), anyInt());

        // A third run would have started with the third start; another account's does.
        when(due.questionsDue(anyInt())).thenReturn(List.of(7L, 8L));
        questions.start();
        verify(attempts, timeout(10_000)).control(eq(8L), any(), anyInt());
        verify(attempts, times(2)).control(eq(7L), any(), anyInt());
        release.countDown();
    }

    @Test
    void shouldCountEachQuestionThatTheRunEndsOverdue() {
        when(attempts.control(eq(7L), any(), anyInt())).thenReturn(2);

        questions.answer(7);

        assertThat(meters.counter(MentorMetrics.PERSONAL_QUESTION, "outcome", "NOT_ANSWERED")
                        .count())
                .isEqualTo(2);
    }

    @Test
    void shouldStartNoMoreThanItsQuestionSlots() throws Exception {
        var release = new CountDownLatch(1);
        when(due.questionsDue(anyInt()))
                .thenReturn(LongStream.rangeClosed(1, PersonalQuestionStarts.SLOTS + 3)
                        .boxed()
                        .toList());
        when(attempts.control(anyLong(), any(), anyInt())).thenAnswer(call -> {
            release.await();
            return 0;
        });

        questions.start();
        verify(attempts, timeout(10_000).times(PersonalQuestionStarts.SLOTS)).control(anyLong(), any(), anyInt());
        questions.start();

        verify(attempts, times(PersonalQuestionStarts.SLOTS)).control(anyLong(), any(), anyInt());
        release.countDown();
    }

    @Test
    void shouldCountAFailureAndTakeTheAccountAgain() {
        when(due.questionsDue(anyInt())).thenReturn(List.of(7L));
        when(attempts.control(anyLong(), any(), anyInt())).thenThrow(new IllegalStateException("broken"));

        // The failed run frees its slot, so a later start takes the account once more.
        await().untilAsserted(() -> {
            questions.start();
            verify(attempts, atLeast(2)).control(anyLong(), any(), anyInt());
        });

        assertThat(failures()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void shouldSurviveATickThatCannotListTheQuestions() {
        when(due.questionsDue(anyInt())).thenThrow(new IllegalStateException("no database"));

        assertThatCode(questions::start).doesNotThrowAnyException();

        assertThat(failures()).isOne();
    }

    @Test
    void shouldCountListingFailuresAtMostOncePerReviewIntervalSoAShortOutageFiresNoAlert() {
        when(due.questionsDue(anyInt())).thenThrow(new IllegalStateException("no database"));

        // Ten ticks of a two-second rhythm: the pass alert fires at ten failures.
        for (int tick = 0; tick < 10; tick++) questions.start();

        assertThat(failures()).isOne();
    }

    private double failures() {
        return meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", "question")
                .count();
    }
}
