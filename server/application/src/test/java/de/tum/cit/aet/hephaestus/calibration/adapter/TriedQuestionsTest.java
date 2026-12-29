package de.tum.cit.aet.hephaestus.calibration.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials.Tried;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews.TrialRun;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TriedQuestionsTest extends BaseUnitTest {
    private static final long READER = 7L;
    private static final long OTHER_ADMIN = 8L;
    private static final long VERSION = 1L;
    /** A later version of the practice that asks the same question. */
    private static final long SAME_QUESTION = 2L;

    private static final long OTHER_QUESTION = 3L;
    private static final Instant START = Instant.parse("2026-12-24T08:00:00Z");

    @ParameterizedTest(name = "{0} trial, practice {1}: {2}")
    @CsvSource({
        "QUEUED,QUEUED,RUNNING",
        "RUNNING,READY,RUNNING",
        // The run gave its candidate, and admission has not decided about it.
        "RUNNING,DONE,RUNNING",
        "COMPLETE,DONE,ANSWERED",
        "COMPLETE,WITHHELD,NO_ANSWER",
        // Admission refused the candidate.
        "PARTIAL,DONE,NO_ANSWER",
        "PARTIAL,WITHHELD,NO_ANSWER",
        "FAILED,FAILED,NO_ANSWER",
        "FAILED,DONE,NO_ANSWER",
        "CANCELLED,WITHHELD,NO_ANSWER",
        "CANCELLED,DONE,NO_ANSWER",
    })
    void shouldReadTheStateOfOneTrial(ReviewStatus status, ReviewPracticeStatus practice, PracticeTrialState expected) {
        var run = run(VERSION, READER, status, practice, 0);

        assertThat(tried(READER, run)).isEqualTo(new Tried(expected, run.reviewId()));
        assertThat(tried(OTHER_ADMIN, run)).isEqualTo(new Tried(expected, null));
    }

    @Test
    void shouldSayNotTriedWithoutATrialOfTheQuestion() {
        assertThat(tried(READER)).isEqualTo(new Tried(PracticeTrialState.NOT_TRIED, null));
        assertThat(tried(READER, answered(OTHER_QUESTION, READER, 0)))
                .isEqualTo(new Tried(PracticeTrialState.NOT_TRIED, null));
    }

    @Test
    void shouldCountTheBestStateWhateverTheOrderOfTheTrials() {
        var running = run(VERSION, READER, ReviewStatus.RUNNING, ReviewPracticeStatus.READY, 3);
        var refused = run(VERSION, READER, ReviewStatus.PARTIAL, ReviewPracticeStatus.DONE, 2);
        var answered = answered(SAME_QUESTION, READER, 1);

        assertThat(tried(READER, running, refused))
                .isEqualTo(new Tried(PracticeTrialState.NO_ANSWER, refused.reviewId()));
        assertThat(tried(READER, running, refused, answered))
                .isEqualTo(new Tried(PracticeTrialState.ANSWERED, answered.reviewId()));
        assertThat(tried(READER, answered, refused, running))
                .isEqualTo(new Tried(PracticeTrialState.ANSWERED, answered.reviewId()));
    }

    @Test
    void shouldNameTheReadersNewestTrialInTheStateAndNoOther() {
        var earlier = answered(VERSION, READER, 1);
        var latest = answered(SAME_QUESTION, READER, 2);
        var theirs = answered(VERSION, OTHER_ADMIN, 3);
        var ownFailure = run(VERSION, READER, ReviewStatus.FAILED, ReviewPracticeStatus.FAILED, 4);
        // A trial whose requester was erased belongs to nobody.
        var nobodys = run(VERSION, null, ReviewStatus.COMPLETE, ReviewPracticeStatus.DONE, 5);

        assertThat(tried(READER, latest, theirs, earlier, ownFailure, nobodys).ownTrialId())
                .isEqualTo(latest.reviewId());
        // The reader's failed trial is not the answer that the state reports.
        assertThat(tried(READER, theirs, ownFailure)).isEqualTo(new Tried(PracticeTrialState.ANSWERED, null));
        assertThat(tried(READER, nobodys)).isEqualTo(new Tried(PracticeTrialState.ANSWERED, null));
    }

    @Test
    void shouldAnswerEachVersionForItsOwnQuestion() {
        var trial = answered(VERSION, READER, 0);

        assertThat(TriedQuestions.of(
                        Map.of(
                                VERSION, Set.of(VERSION, SAME_QUESTION),
                                SAME_QUESTION, Set.of(VERSION, SAME_QUESTION),
                                OTHER_QUESTION, Set.of(OTHER_QUESTION)),
                        List.of(trial),
                        READER))
                .containsOnly(
                        Map.entry(VERSION, new Tried(PracticeTrialState.ANSWERED, trial.reviewId())),
                        Map.entry(SAME_QUESTION, new Tried(PracticeTrialState.ANSWERED, trial.reviewId())),
                        Map.entry(OTHER_QUESTION, new Tried(PracticeTrialState.NOT_TRIED, null)));
    }

    private static Tried tried(long reader, TrialRun... runs) {
        return Objects.requireNonNull(
                TriedQuestions.of(Map.of(VERSION, Set.of(VERSION, SAME_QUESTION)), List.of(runs), reader)
                        .get(VERSION));
    }

    private static TrialRun answered(long version, long requester, int minute) {
        return run(version, requester, ReviewStatus.COMPLETE, ReviewPracticeStatus.DONE, minute);
    }

    private static TrialRun run(
            long version, @Nullable Long requester, ReviewStatus status, ReviewPracticeStatus practice, int minute) {
        return new TrialRun(version, UUID.randomUUID(), requester, status, practice, START.plusSeconds(60L * minute));
    }
}
