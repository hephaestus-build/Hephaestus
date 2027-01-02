package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardFeedbackReply.Accepted;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardFeedbackReply.Refused;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class BoardFeedbackReplyTest {
    private static final UUID READ = UUID.fromString("0000000a-0000-0000-0000-000000000001");

    private static BoardFeedbackReply.Checked check(String body, String... citations) {
        return BoardFeedbackReply.check(body, List.of(citations), Set.of(READ));
    }

    @Test
    void shouldAcceptWordsThatCiteWhatTheModelRead() {
        assertThat(check("Frank's route has no fallback.", READ.toString(), READ.toString()))
                .isEqualTo(new Accepted("Frank's route has no fallback.", Set.of(READ)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "a\u0000"})
    void shouldRefuseATextThatCannotBeStored(String body) {
        assertThat(check(body, READ.toString())).isEqualTo(Refused.TEXT_INVALID);
    }

    @Test
    void shouldRefuseALongerText() {
        assertThat(check("a".repeat(BoardFeedbackReply.MAX_BODY), READ.toString()))
                .isInstanceOf(Accepted.class);
        assertThat(check("a".repeat(BoardFeedbackReply.MAX_BODY + 1), READ.toString()))
                .isEqualTo(Refused.TEXT_INVALID);
    }

    @Test
    void shouldRefuseWordsThatRestOnNothingThatTheModelRead() {
        assertThat(check("a")).isEqualTo(Refused.NO_CITATION);
        assertThat(check("a", "L16")).isEqualTo(Refused.UNKNOWN_CITATION);
        assertThat(check("a", READ.toString(), UUID.randomUUID().toString())).isEqualTo(Refused.UNKNOWN_CITATION);
    }

    @ParameterizedTest
    @CsvSource({"This Score is low, true", "The team ranked it, true", "The upgrade is planned, false"})
    void shouldRefuseAWordThatGrades(String body, boolean refused) {
        assertThat(check(body, READ.toString()) == Refused.GRADE_WORD).isEqualTo(refused);
    }
}
