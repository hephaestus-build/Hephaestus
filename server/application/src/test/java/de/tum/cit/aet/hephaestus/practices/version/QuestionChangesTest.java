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
    void shouldGiveTheTimeOfTheFirstLaterVersionThatAsksSomethingElse() {
        // The order of the rows and the order of the times say nothing: the number does.
        var history = List.of(
                saved(14, 1, 4, "c", 10), saved(11, 1, 1, "a", 1), saved(13, 1, 3, "b", 30), saved(12, 1, 2, "a", 2));

        assertThat(QuestionChanges.first(Set.of(11L, 12L, 13L, 14L), history))
                .containsOnly(Map.entry(11L, at(30)), Map.entry(12L, at(30)), Map.entry(13L, at(10)));
    }

    @Test
    void shouldNotCountAProposedVersionAsAChangeButAnswerForOne() {
        var history = List.of(
                saved(11, 1, 1, "a", 1), proposed(12, 1, 2, "b", 2), saved(13, 1, 3, "a", 3), saved(14, 1, 4, "b", 4));

        assertThat(QuestionChanges.first(Set.of(11L, 12L), history))
                .containsOnly(Map.entry(11L, at(4)), Map.entry(12L, at(3)));
    }

    @Test
    void shouldKeepPracticesApartAndLeaveOutAnUnknownVersion() {
        var history = List.of(saved(11, 1, 1, "a", 1), saved(21, 2, 1, "a", 1), saved(22, 2, 2, "b", 2));

        assertThat(QuestionChanges.first(Set.of(11L, 21L, 99L), history)).containsOnly(Map.entry(21L, at(2)));
        assertThat(QuestionChanges.first(Set.of(), List.of())).isEmpty();
    }

    private static VersionQuestion saved(long id, long practiceId, int number, String digest, int second) {
        return new VersionQuestion(id, practiceId, number, digest, at(second), false);
    }

    private static VersionQuestion proposed(long id, long practiceId, int number, String digest, int second) {
        return new VersionQuestion(id, practiceId, number, digest, at(second), true);
    }

    private static Instant at(int second) {
        return START.plusSeconds(second);
    }
}
