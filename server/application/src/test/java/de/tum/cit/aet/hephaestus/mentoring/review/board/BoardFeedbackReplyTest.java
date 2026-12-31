package de.tum.cit.aet.hephaestus.mentoring.review.board;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.review.board.BoardFeedbackReply.Accepted;
import de.tum.cit.aet.hephaestus.mentoring.review.board.BoardFeedbackReply.Refused;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class BoardFeedbackReplyTest {
    private static final UUID READ = UUID.fromString("0000000a-0000-0000-0000-000000000001");

    private final ObjectMapper json = new ObjectMapper();

    private BoardFeedbackReply.Checked check(String answer) {
        return BoardFeedbackReply.check(json, answer, Set.of(READ));
    }

    private static String answer(String body, String citations) {
        return "{\"body\": \"" + body + "\", \"citations\": [" + citations + "]}";
    }

    private static String id(UUID id) {
        return "\"" + id + "\"";
    }

    @ParameterizedTest
    @ValueSource(strings = {"%s", "```json\n%s\n```"})
    void shouldAcceptAnAnswerThatCitesWhatTheModelRead(String form) {
        assertThat(check(form.formatted(answer("Frank's route has no fallback.", id(READ)))))
                .isEqualTo(new Accepted("Frank's route has no fallback.", Set.of(READ)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "No JSON",
                "{\"body\": ",
                "{\"body\": \"a\"}",
                "{\"body\": \"a\", \"citations\": [], \"more\": 1}",
                "{\"body\": 1, \"citations\": []}",
                "{\"body\": \" \", \"citations\": []}",
                "{\"body\": \"a\\u0000\", \"citations\": []}",
                "{\"body\": \"a\", \"citations\": \"x\"}",
                "{\"body\": \"a\", \"citations\": [1]}",
                "{\"body\": \"a\", \"citations\": [\"L16\"]}"
            })
    void shouldRefuseAnotherShape(String answer) {
        assertThat(check(answer)).isEqualTo(Refused.MALFORMED);
    }

    @Test
    void shouldRefuseTooMuch() {
        assertThat(check(answer("a".repeat(BoardFeedbackReply.MAX_BODY + 1), id(READ))))
                .isEqualTo(Refused.MALFORMED);
        assertThat(check(answer(
                        "a", String.join(",", Collections.nCopies(BoardFeedbackReply.MAX_CITATIONS + 1, id(READ))))))
                .isEqualTo(Refused.MALFORMED);
    }

    @Test
    void shouldRefuseAnAnswerThatRestsOnNothingThatTheModelRead() {
        assertThat(check(answer("a", ""))).isEqualTo(Refused.NO_CITATION);
        assertThat(check(answer("a", id(READ) + "," + id(UUID.randomUUID())))).isEqualTo(Refused.UNKNOWN_CITATION);
    }

    @ParameterizedTest
    @CsvSource({"This Score is low, true", "The team ranked it, true", "The upgrade is planned, false"})
    void shouldRefuseAWordThatGrades(String body, boolean refused) {
        assertThat(check(answer(body, id(READ))) == Refused.GRADE_WORD).isEqualTo(refused);
    }
}
