package de.tum.cit.aet.hephaestus.evaluation.runs.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeTrials.Tried;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews.TrialRun;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TriedQuestionsTest extends BaseUnitTest {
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
        var run = run(VERSION, status, practice, 0);

        assertThat(tried(run)).isEqualTo(new Tried(expected, run.reviewId()));
    }

    @Test
    void shouldSayNotTriedWithoutATrialOfTheQuestion() {
        assertThat(tried()).isEqualTo(new Tried(PracticeTrialState.NOT_TRIED, null));
        assertThat(tried(answered(OTHER_QUESTION, 0))).isEqualTo(new Tried(PracticeTrialState.NOT_TRIED, null));
    }

    @Test
    void shouldCountTheBestStateWhateverTheOrderOfTheTrials() {
        var running = run(VERSION, ReviewStatus.RUNNING, ReviewPracticeStatus.READY, 3);
        var refused = run(VERSION, ReviewStatus.PARTIAL, ReviewPracticeStatus.DONE, 2);
        var answered = answered(SAME_QUESTION, 1);

        assertThat(tried(running, refused)).isEqualTo(new Tried(PracticeTrialState.NO_ANSWER, refused.reviewId()));
        assertThat(tried(running, refused, answered))
                .isEqualTo(new Tried(PracticeTrialState.ANSWERED, answered.reviewId()));
        assertThat(tried(answered, refused, running))
                .isEqualTo(new Tried(PracticeTrialState.ANSWERED, answered.reviewId()));
    }

    @Test
    void shouldNameTheNewestTrialInTheStateAndNeverASavedOne() {
        var earlier = answered(VERSION, 1);
        var latest = answered(SAME_QUESTION, 2);
        var failure = run(VERSION, ReviewStatus.FAILED, ReviewPracticeStatus.FAILED, 3);
        var saved = new TrialRun(
                VERSION,
                UUID.randomUUID(),
                true,
                ReviewStatus.COMPLETE,
                ReviewPracticeStatus.DONE,
                START.plusSeconds(600));

        assertThat(tried(latest, earlier, failure, saved))
                .isEqualTo(new Tried(PracticeTrialState.ANSWERED, latest.reviewId()));
        // The failed trial is not the answer that the state reports.
        assertThat(tried(failure, saved)).isEqualTo(new Tried(PracticeTrialState.ANSWERED, null));
    }

    @Test
    void shouldAnswerEachVersionForItsOwnQuestion() {
        var trial = answered(VERSION, 0);

        assertThat(TriedQuestions.of(
                        Map.of(
                                VERSION, Set.of(VERSION, SAME_QUESTION),
                                SAME_QUESTION, Set.of(VERSION, SAME_QUESTION),
                                OTHER_QUESTION, Set.of(OTHER_QUESTION)),
                        List.of(trial)))
                .containsOnly(
                        Map.entry(VERSION, new Tried(PracticeTrialState.ANSWERED, trial.reviewId())),
                        Map.entry(SAME_QUESTION, new Tried(PracticeTrialState.ANSWERED, trial.reviewId())),
                        Map.entry(OTHER_QUESTION, new Tried(PracticeTrialState.NOT_TRIED, null)));
    }

    private static Tried tried(TrialRun... runs) {
        return Objects.requireNonNull(TriedQuestions.of(Map.of(VERSION, Set.of(VERSION, SAME_QUESTION)), List.of(runs))
                .get(VERSION));
    }

    private static TrialRun answered(long version, int minute) {
        return run(version, ReviewStatus.COMPLETE, ReviewPracticeStatus.DONE, minute);
    }

    private static TrialRun run(long version, ReviewStatus status, ReviewPracticeStatus practice, int minute) {
        return new TrialRun(version, UUID.randomUUID(), false, status, practice, START.plusSeconds(60L * minute));
    }
}
