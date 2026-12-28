package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.VersionAt;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.VersionQuestion;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class QuestionChangesTest {
    private static final Instant START = Instant.parse("2026-10-14T00:00:00Z");

    @Test
    void shouldGiveTheTimeOfTheFirstLaterUseThatAsksSomethingElse() {
        // The order of the rows and the order of the times say nothing: the id of the use does.
        var history = List.of(used(14, 1, 4, 3, 10), used(11, 1, 1, 1, 1), used(13, 1, 3, 2, 30), used(12, 1, 2, 1, 2));

        assertThat(QuestionChanges.first(atEnd(11L, 12L, 13L, 14L), history))
                .containsOnly(Map.entry(asked(11), at(30)), Map.entry(asked(12), at(30)), Map.entry(asked(13), at(10)));
    }

    @Test
    void shouldNotCountAVersionThatWasNeverInUseButAnswerForOne() {
        var history = List.of(used(11, 1, 1, 1, 1), neverUsed(12, 1, 2, 2), used(13, 1, 3, 1, 3), used(14, 1, 4, 2, 4));

        assertThat(QuestionChanges.first(atEnd(11L, 12L), history))
                .containsOnly(Map.entry(asked(11), at(4)), Map.entry(asked(12), at(3)));
    }

    @Test
    void shouldFollowTheUsesAndNotTheNumbersWhenAnEarlierVersionIsUsedAgain() {
        var history = List.of(
                new VersionQuestion(12, 1, 2, 2, 1L, at(1)),
                new VersionQuestion(11, 1, 1, 1, 2L, at(2)),
                new VersionQuestion(12, 1, 2, 2, 3L, at(3)));

        var firstUse = new VersionAt(12, at(1));
        var between = new VersionAt(11, at(2));
        assertThat(QuestionChanges.first(Set.of(firstUse, between, asked(12)), history))
                .containsOnly(Map.entry(firstUse, at(2)), Map.entry(between, at(3)));
    }

    @Test
    void shouldKeepPracticesApartAndLeaveOutAnUnknownVersion() {
        var history = List.of(used(11, 1, 1, 1, 1), used(21, 2, 1, 1, 1), used(22, 2, 2, 2, 2));

        assertThat(QuestionChanges.first(atEnd(11L, 21L, 99L), history)).containsOnly(Map.entry(asked(21), at(2)));
        assertThat(QuestionChanges.first(Set.of(), List.of())).isEmpty();
    }

    @Test
    void shouldCountFromTheUseThatWasThereAtTheTimeOfTheResult() {
        var history = List.of(
                new VersionQuestion(11, 1, 1, 1, 1L, at(10)),
                new VersionQuestion(12, 1, 2, 2, 2L, at(20)),
                new VersionQuestion(11, 1, 1, 1, 3L, at(30)),
                new VersionQuestion(13, 1, 3, 3, 4L, at(40)));

        assertThat(QuestionChanges.first(
                        Set.of(
                                new VersionAt(11, at(5)),
                                new VersionAt(11, at(10)),
                                new VersionAt(11, at(29)),
                                new VersionAt(11, at(30))),
                        history))
                .containsOnly(
                        Map.entry(new VersionAt(11, at(5)), at(20)),
                        Map.entry(new VersionAt(11, at(10)), at(20)),
                        Map.entry(new VersionAt(11, at(29)), at(20)),
                        Map.entry(new VersionAt(11, at(30)), at(40)));
    }

    private static VersionAt asked(long id) {
        return new VersionAt(id, at(99));
    }

    private static Set<VersionAt> atEnd(Long... ids) {
        return Stream.of(ids).map(QuestionChangesTest::asked).collect(Collectors.toSet());
    }

    /** Used once, in the order of the ids. */
    private static VersionQuestion used(long id, long practiceId, int number, long meaningKey, int second) {
        return new VersionQuestion(id, practiceId, number, meaningKey, id, at(second));
    }

    private static VersionQuestion neverUsed(long id, long practiceId, int number, long meaningKey) {
        return new VersionQuestion(id, practiceId, number, meaningKey, null, null);
    }

    private static Instant at(int second) {
        return START.plusSeconds(second);
    }
}
