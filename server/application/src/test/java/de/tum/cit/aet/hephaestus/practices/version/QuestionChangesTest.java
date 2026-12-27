package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.VersionQuestion;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class QuestionChangesTest {
    private static final Instant START = Instant.parse("2026-10-14T00:00:00Z");

    @Test
    void shouldGiveTheTimeOfTheFirstLaterUseThatAsksSomethingElse() {
        // The order of the rows and the order of the times say nothing: the id of the use does.
        var history = List.of(used(14, 1, 4, 3, 10), used(11, 1, 1, 1, 1), used(13, 1, 3, 2, 30), used(12, 1, 2, 1, 2));

        assertThat(QuestionChanges.first(Set.of(11L, 12L, 13L, 14L), history))
                .containsOnly(Map.entry(11L, at(30)), Map.entry(12L, at(30)), Map.entry(13L, at(10)));
    }

    @Test
    void shouldNotCountAVersionThatWasNeverInUseButAnswerForOne() {
        var history = List.of(used(11, 1, 1, 1, 1), neverUsed(12, 1, 2, 2), used(13, 1, 3, 1, 3), used(14, 1, 4, 2, 4));

        assertThat(QuestionChanges.first(Set.of(11L, 12L), history))
                .containsOnly(Map.entry(11L, at(4)), Map.entry(12L, at(3)));
    }

    @Test
    void shouldFollowTheUsesAndNotTheNumbersWhenAnEarlierVersionIsUsedAgain() {
        var history = List.of(
                new VersionQuestion(12, 1, 2, 2, 1L, at(1)),
                new VersionQuestion(11, 1, 1, 1, 2L, at(2)),
                new VersionQuestion(12, 1, 2, 2, 3L, at(3)));

        assertThat(QuestionChanges.first(Set.of(11L, 12L), history))
                .containsOnly(Map.entry(12L, at(2)), Map.entry(11L, at(3)));
    }

    @Test
    void shouldKeepPracticesApartAndLeaveOutAnUnknownVersion() {
        var history = List.of(used(11, 1, 1, 1, 1), used(21, 2, 1, 1, 1), used(22, 2, 2, 2, 2));

        assertThat(QuestionChanges.first(Set.of(11L, 21L, 99L), history)).containsOnly(Map.entry(21L, at(2)));
        assertThat(QuestionChanges.first(Set.of(), List.of())).isEmpty();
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
