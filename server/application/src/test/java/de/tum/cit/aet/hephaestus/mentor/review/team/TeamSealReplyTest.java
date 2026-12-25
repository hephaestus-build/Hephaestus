package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Refused;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Path;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Rule;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/** The check of a seal post that the model wrote (RV3 V24, V25, V32, V33). */
@Tag("unit")
class TeamSealReplyTest {
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");
    private static final TeamSealReply.MemberNames MEMBERS =
            new TeamSealReply.MemberNames(Set.of("Alex Morgan", "Jo"), Set.of("alex-m"));

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID version = UUID.randomUUID();
    private final UUID observation = UUID.randomUUID();
    private final TeamSealPacket packet = packet();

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
                + observation + "\"],\"choice\":null,\"revisits\":[]}");

        assertThat(checked)
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.citations()).containsExactly(observation));
    }

    @Test
    void shouldRefuseAReplyWithNoCitation() {
        assertThat(check("{\"body\":\"The route has no fallback.\",\"citations\":[],\"choice\":null,\"revisits\":[]}"))
                .isEqualTo(new Refused(Reason.NO_CITATION));
    }

    /** V32, V33: a result of another team, of a person's review or of no review the packet read is never cited. */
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
                REPLY     | UNKNOWN_KEY | {"body":"The route.","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"],"choice":null,"revisits":[],"draftNote":"Try this"}
                REPLY     | UNKNOWN_KEY | {"body":"The route.","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"],"choice":null,"draftNote":"Try this"}
                BODY      | WRONG_TYPE  | {"body":7,"citations":[],"choice":null,"revisits":[]}
                BODY      | WRONG_FORM  | {"body":"   ","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"],"choice":null,"revisits":[]}
                BODY      | WRONG_FORM  | {"body":"The \\u0000 route.","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"],"choice":null,"revisits":[]}
                BODY      | WRONG_FORM  | {"body":"The \\ud800 route.","citations":["3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01"],"choice":null,"revisits":[]}
                CITATIONS | WRONG_TYPE  | {"body":"The route.","citations":"3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01","choice":null,"revisits":[]}
                CITATIONS | WRONG_FORM  | {"body":"The route.","citations":["3F6B2A52-0D8E-4C1F-9B55-6A0E8A8F1C01"],"choice":null,"revisits":[]}
                CITATIONS | WRONG_FORM  | {"body":"The route.","citations":["3f6b2a52-d8e-4c1f-9b55-6a0e8a8f1c01"],"choice":null,"revisits":[]}
                CITATIONS | WRONG_FORM  | {"body":"The route.","citations":[7],"choice":null,"revisits":[]}
                """)
    void shouldRefuseAReplyOfAnotherShapeWithItsPathAndRule(Path path, Rule rule, String output) {
        assertThat(check(output)).isEqualTo(malformed(path, rule));
    }

    @Test
    void shouldRefuseABodyPastItsBoundAndTooManyCitations() {
        assertThat(check(reply("a".repeat(TeamSealReply.MAX_BODY + 1), observation)))
                .isEqualTo(malformed(Path.BODY, Rule.OUT_OF_RANGE));
        var many = new UUID[TeamSealReply.MAX_CITATIONS + 1];
        Arrays.fill(many, observation);
        assertThat(check(reply("The route has no fallback.", many)))
                .isEqualTo(malformed(Path.CITATIONS, Rule.OUT_OF_RANGE));
        assertThat(check(reply("a".repeat(TeamSealReply.MAX_BODY), observation)))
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
                "Alex Morgan left the route without a fallback.",
                "As alex  MORGAN noted, the route has no fallback.",
                "alex-m planned the route.",
                "The route, per Jo, has no fallback.",
                // A word of a longer name, written as a name.
                "Alex's section skips the threat model.",
                "Morgan's map of the route has no fallback.",
                // The whole name with another separator, or none.
                "AlexMorgan planned the route.",
                "Alex-Morgan planned the route.",
                "Alex_Morgan planned the route.",
                "Alex\u00A0Morgan planned the route."
            })
    void shouldRefuseABodyThatNamesAMemberAsAWholeWord(String body) {
        assertThat(check(reply(body, observation))).isEqualTo(new Refused(Reason.MEMBER_NAME));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Alexander's map of the route has no fallback.",
                "The journey shows no fallback route.",
                "The route lacks a joint fallback."
            })
    void shouldAcceptAWordThatOnlyContainsAMembersName(String body) {
        assertThat(check(reply(body, observation))).isInstanceOf(Accepted.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "This route would score low.",
                "The plan is graded as weak.",
                "Your RATING drops without a fallback.",
                "The team ranks third on routes.",
                "Top percentile for routes."
            })
    void shouldRefuseABodyThatGradesTheTeam(String body) {
        assertThat(check(reply(body, observation))).isEqualTo(new Refused(Reason.GRADE_WORD));
    }

    @Test
    void shouldAcceptAWordThatOnlyContainsAGradeWord() {
        assertThat(check(reply("The scoreboard_route and the underscore label are unclear.", observation)))
                .isInstanceOf(Accepted.class);
    }

    /** A single word of a member's longer name is an ordinary word: "Will Turner" does not refuse every "will". */
    @Test
    void shouldAcceptACommonWordThatIsOnlyPartOfAMembersName() {
        var reply = reply("The team will add a fallback route.", observation);

        assertThat(TeamSealReply.check(
                        mapper,
                        reply,
                        packet,
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of("Will Turner"), Set.of("wturner"))))
                .isInstanceOf(Accepted.class);
        assertThat(TeamSealReply.check(
                        mapper,
                        reply("wturner left the route open.", observation),
                        packet,
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of("Will Turner"), Set.of("wturner"))))
                .isEqualTo(new Refused(Reason.MEMBER_NAME));
    }

    /** A login is matched only whole: the login {@code the-coder} refuses itself, never every "The". */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "The route has no fallback.|true",
                "The code was left open.|true",
                "the-coder left the route open.|false",
                "THE_CODER left the route open.|false"
            })
    void shouldMatchALoginOnlyAsAWhole(String body, boolean accepted) {
        var names = new TeamSealReply.MemberNames(Set.of(), Set.of("the-coder"));

        var checked = TeamSealReply.check(mapper, reply(body, observation), packet, List.of(), names);

        if (accepted) assertThat(checked).isInstanceOf(Accepted.class);
        else assertThat(checked).isEqualTo(new Refused(Reason.MEMBER_NAME));
    }

    /**
     * A display name stored in capitals is a name in any writing of it, and a reply in capitals names a member too.
     * The same word in lower case stays an ordinary word.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "Alice's section skips the threat model.|false",
                "ALICE's section skips the threat model.|false",
                "SMITH reviewed the route.|false",
                "alice smith reviewed the route.|false",
                "The smith of the route left no fallback.|true"
            })
    void shouldMatchANameStoredOrWrittenInCapitals(String body, boolean accepted) {
        var names = new TeamSealReply.MemberNames(Set.of("ALICE SMITH"), Set.of());

        var checked = TeamSealReply.check(mapper, reply(body, observation), packet, List.of(), names);

        if (accepted) assertThat(checked).isInstanceOf(Accepted.class);
        else assertThat(checked).isEqualTo(new Refused(Reason.MEMBER_NAME));
    }

    /**
     * A word in a script without case has no ordinary lower-case form, so each word of the name refuses as written.
     * The "will" of "Will Turner" stays an ordinary word.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "The entrance check that 山田 proposed is still open.|false",
                "太郎 left the route open.|false",
                "The team will add a fallback route.|true",
                "Will left the route open.|false"
            })
    void shouldMatchEachWordOfANameInAScriptWithoutCase(String body, boolean accepted) {
        var names = new TeamSealReply.MemberNames(Set.of("山田 太郎", "Will Turner"), Set.of());

        var checked = TeamSealReply.check(mapper, reply(body, observation), packet, List.of(), names);

        if (accepted) assertThat(checked).isInstanceOf(Accepted.class);
        else assertThat(checked).isEqualTo(new Refused(Reason.MEMBER_NAME));
    }

    private static Refused malformed(Path path, Rule rule) {
        return new Refused(Reason.MALFORMED, new ReplyShape(path, rule));
    }

    private TeamSealReply.Checked check(String output) {
        return TeamSealReply.check(mapper, output, packet, List.of(), MEMBERS);
    }

    private String reply(String body, UUID... citations) {
        var reply = mapper.createObjectNode().put("body", body);
        var array = reply.putArray("citations");
        for (var citation : citations) array.add(citation.toString());
        reply.putNull("choice");
        reply.putArray("revisits");
        return mapper.writeValueAsString(reply);
    }

    private TeamSealPacket packet() {
        var row = result(observation, 3, ResultOutcome.NOT_MET, "The route has no fallback", version, SEALED);
        return TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        41,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SEALED,
                        List.of(row),
                        null,
                        List.of(),
                        Set.of(),
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of()),
                        Map.of()));
    }
}
