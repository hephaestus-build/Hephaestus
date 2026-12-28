package de.tum.cit.aet.hephaestus.mentor.review.board;

import static de.tum.cit.aet.hephaestus.mentor.review.board.BoardPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackReply.Refused;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Path;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Rule;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/** The check of board feedback that the model wrote (RV3 V24, V25, V32, V33). */
@Tag("unit")
class BoardFeedbackReplyTest {
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID version = UUID.randomUUID();
    private final UUID observation = UUID.randomUUID();
    private final BoardFeedbackPacket packet = packet();

    @Test
    void shouldAcceptABodyThatCitesAResultOfThePacket() {
        var checked = check(reply("The route still has no fallback, so a failed step strands the user.", observation));

        assertThat(checked).isInstanceOfSatisfying(Accepted.class, accepted -> {
            assertThat(accepted.citations()).containsExactly(observation);
            assertThat(accepted.body()).startsWith("The route");
            assertThat(accepted.toString()).doesNotContain("route");
        });
    }

    @Test
    void shouldCountACitationGivenTwiceOnce() {
        var checked = check("{\"body\":\"The route has no fallback.\",\"citations\":[\"" + observation + "\",\""
                + observation + "\"]}");

        assertThat(checked)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.citations()).containsExactly(observation));
    }

    @Test
    void shouldRefuseAReplyWithNoCitation() {
        assertThat(check("{\"body\":\"The route has no fallback.\",\"citations\":[]}"))
                .isEqualTo(new Refused(Reason.NO_CITATION));
    }

    /** V32, V33: a result of another board, of a person's review or of no review the packet read is never cited. */
    @Test
    void shouldRefuseACitationOfAResultThatThePacketDoesNotHold() {
        assertThat(check(reply("The route has no fallback.", UUID.randomUUID())))
                .isEqualTo(new Refused(Reason.UNKNOWN_CITATION));
        assertThat(check(reply("The route has no fallback.", observation, UUID.randomUUID())))
                .isEqualTo(new Refused(Reason.UNKNOWN_CITATION));
    }

    /**
     * A reply of another shape is refused as a whole, and names the schema path and the rule that it broke. An unknown
     * key is named before a missing one, and never by its name.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                REPLY     | NOT_JSON    | not json
                REPLY     | WRONG_TYPE  | []
                REPLY     | MISSING_KEY | {"body":"The route."}
                REPLY     | UNKNOWN_KEY | {"body":"The route.","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"],"draftNote":"Try this"}
                REPLY     | UNKNOWN_KEY | {"body":"The route.","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"],"choice":null,"draftNote":"Try this"}
                BODY      | WRONG_TYPE  | {"body":7,"citations":[]}
                BODY      | WRONG_FORM  | {"body":"   ","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"]}
                BODY      | WRONG_FORM  | {"body":"The \\u0000 route.","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"]}
                BODY      | WRONG_FORM  | {"body":"The \\ud800 route.","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"]}
                CITATIONS | WRONG_TYPE  | {"body":"The route.","citations":"3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"}
                CITATIONS | WRONG_FORM  | {"body":"The route.","citations":["3F6B2A52-0D8E-4C1F-9B55-6A0E8A8F1C01"]}
                CITATIONS | WRONG_FORM  | {"body":"The route.","citations":["3f6b2a52-d8e-4c1f-9b55-6a0e8a8f1c01"]}
                CITATIONS | WRONG_FORM  | {"body":"The route.","citations":[7]}
                """)
    void shouldRefuseAReplyOfAnotherShapeWithItsPathAndRule(Path path, Rule rule, String output) {
        assertThat(check(output)).isEqualTo(malformed(path, rule));
    }

    @Test
    void shouldRefuseABodyPastItsBoundAndTooManyCitations() {
        assertThat(check(reply("a".repeat(BoardFeedbackReply.MAX_BODY + 1), observation)))
                .isEqualTo(malformed(Path.BODY, Rule.OUT_OF_RANGE));
        var many = new UUID[BoardFeedbackReply.MAX_CITATIONS + 1];
        Arrays.fill(many, observation);
        assertThat(check(reply("The route has no fallback.", many)))
                .isEqualTo(malformed(Path.CITATIONS, Rule.OUT_OF_RANGE));
        // The bound counts characters, so one outside the basic plane counts once.
        assertThat(check(reply("😀".repeat(BoardFeedbackReply.MAX_BODY), observation)))
                .isInstanceOf(Accepted.class);
    }

    /** A refusal carries a shape exactly when the reply is malformed, so a log never names a path for another reason. */
    @Test
    void shouldCarryAShapeExactlyWhenTheReplyIsMalformed() {
        assertThat(new Refused(Reason.NO_CITATION).shape()).isNull();
        assertThatIllegalArgumentException().isThrownBy(() -> new Refused(Reason.MALFORMED));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Refused(Reason.NO_CITATION, new ReplyShape(Path.BODY, Rule.WRONG_TYPE)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "This route would score low.",
                "The plan is graded as weak.",
                "Your RATING drops without a fallback.",
                "The plan ranks third on routes.",
                "Top percentile for routes."
            })
    void shouldRefuseABodyThatGradesTheBoard(String body) {
        assertThat(check(reply(body, observation))).isEqualTo(new Refused(Reason.GRADE_WORD));
    }

    @Test
    void shouldAcceptAWordThatOnlyContainsAGradeWord() {
        assertThat(check(reply("The scoreboard_route and the underscore label are unclear.", observation)))
                .isInstanceOf(Accepted.class);
    }

    private static Refused malformed(Path path, Rule rule) {
        return new Refused(Reason.MALFORMED, new ReplyShape(path, rule));
    }

    private BoardFeedbackReply.Checked check(String output) {
        return BoardFeedbackReply.check(mapper, output, packet);
    }

    private String reply(String body, UUID... citations) {
        var reply = mapper.createObjectNode().put("body", body);
        var array = reply.putArray("citations");
        for (var citation : citations) array.add(citation.toString());
        return mapper.writeValueAsString(reply);
    }

    private BoardFeedbackPacket packet() {
        var row = result(observation, 3, ResultOutcome.NOT_MET, "The route has no fallback", version, SEALED);
        return BoardFeedbackPacket.of(
                mapper, new BoardFeedbackPacket.Input(41, 70, UUID.randomUUID(), SEALED, List.of(row), null));
    }
}
