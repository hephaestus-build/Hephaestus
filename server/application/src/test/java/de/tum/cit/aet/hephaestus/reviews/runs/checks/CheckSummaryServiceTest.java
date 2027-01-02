package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Change;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Status;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Summary;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSummaryRepository.LeftOut;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSummaryRepository.Piece;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CheckSummaryServiceTest extends BaseUnitTest {
    private static final Question CLARITY = new Question(1, "Is it clear?", List.of(5L), Set.of(6L), true);
    private static final Question TONE = new Question(2, "Is it about the code?", List.of(5L, 6L), Set.of(), true);
    private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");

    private static Piece piece(Question question, long item, @Nullable Double score, boolean inconclusive) {
        return new Piece(question, item, NOW, score, inconclusive);
    }

    @Test
    void shouldCountEachQuestionForItselfAndOnlyDecidedWorkInItsStatus() {
        var pieces = List.of(
                piece(CLARITY, 10, null, true),
                piece(CLARITY, 11, null, false),
                piece(CLARITY, 12, 1.0, true),
                piece(TONE, 12, 0.0, false),
                piece(CLARITY, 13, 0.5, false),
                piece(CLARITY, 14, 1.0, false));
        assertThat(CheckSummaryService.own(pieces, NOW, NOW))
                .containsExactly(
                        new Summary(CLARITY, 2, 1, 0, 1, 1, null, Status.NOT_ENOUGH_YET, null),
                        new Summary(TONE, 0, 0, 1, 0, 0, null, Status.NOT_ENOUGH_YET, null));
    }

    @Test
    void shouldTakeTheStatusFromItsOwnDaysWhateverThePeriodOfTheCounts() {
        var old = NOW.minus(Duration.ofDays(1));
        var pieces = Stream.concat(
                        IntStream.range(0, 4).mapToObj(item -> piece(CLARITY, item, 1.0, false)),
                        IntStream.range(4, 8).mapToObj(item -> new Piece(CLARITY, item, old, 0.0, false)))
                .toList();
        assertThat(CheckSummaryService.own(pieces, old, NOW))
                .containsExactly(new Summary(CLARITY, 4, 0, 4, 0, 0, null, Status.GOING_WELL, null));
        assertThat(CheckSummaryService.own(pieces, NOW, old))
                .containsExactly(new Summary(CLARITY, 4, 0, 0, 0, 0, null, Status.MIXED, Change.IMPROVING));
    }

    @Test
    void shouldCountLeftOutWorkOnlyWhereNoOtherCheckStands() {
        assertThat(CheckSummaryService.all(
                        List.of(piece(CLARITY, 10, 0.0, false)),
                        List.of(new LeftOut(CLARITY, 10), new LeftOut(CLARITY, 11), new LeftOut(TONE, 10))))
                .containsExactly(
                        new Summary(CLARITY, 0, 0, 1, 0, 0, 1, null, null),
                        new Summary(TONE, 0, 0, 0, 0, 0, 1, null, null));
    }

    @ParameterizedTest
    @CsvSource({
        "1 1 1, NOT_ENOUGH_YET",
        "1 1 1 1, GOING_WELL",
        // Exactly 80 and 50 percent, and just below.
        "1 1 1 1 0, GOING_WELL",
        "1 1 1 0.5 0.5 1 1 0, MIXED",
        "1 1 0 0, MIXED",
        "1 0.5 0 0, NEEDS_ATTENTION",
        // The ninth does not count.
        "1 1 1 1 1 1 1 0 0, GOING_WELL",
        "0 0 0 0 1 1 1 0 1, NEEDS_ATTENTION"
    })
    void shouldTakeTheMeanOfTheNewestEight(String newestFirst, Status status) {
        assertThat(CriterionStatus.status(scores(newestFirst))).isEqualTo(status);
    }

    @ParameterizedTest
    @CsvSource({
        "1 1 1 0 0 0 0, ",
        "1 1 1 0 0 0 0 0, IMPROVING",
        "1 1 0.5 0 0 0 0 0, ",
        "0 0 0 0 0 1 1 1, DECLINING",
        "0 0 0.5 0 1 1 1 0, ",
        "1 1 1 0 0 0 0 0 1, IMPROVING"
    })
    void shouldNameAChangeOfThreePiecesOfWorkBetweenTheHalvesOfEight(String newestFirst, @Nullable Change change) {
        assertThat(CriterionStatus.change(scores(newestFirst))).isEqualTo(change);
    }

    private static List<Double> scores(String newestFirst) {
        return Arrays.stream(newestFirst.split(" ")).map(Double::valueOf).toList();
    }
}
