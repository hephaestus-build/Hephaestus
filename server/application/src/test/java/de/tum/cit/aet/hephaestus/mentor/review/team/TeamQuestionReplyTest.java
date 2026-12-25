package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestions;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamQuestionReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamQuestionReply.Refused;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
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
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/** The check of an answer to a member's question that the model wrote, and the post it becomes (RV3b4). */
@Tag("unit")
class TeamQuestionReplyTest {
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");
    private static final TeamSealReply.MemberNames MEMBERS =
            new TeamSealReply.MemberNames(Set.of("Alex Morgan", "Jo"), Set.of("alex-m"));

    private final ObjectMapper mapper = new ObjectMapper();
    private final ReviewScope.Team team = new ReviewScope.Team(41, UUID.randomUUID());
    private final UUID review = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final UUID observation = UUID.randomUUID();
    private final UUID question = UUID.randomUUID();
    private final UUID earlier = UUID.randomUUID();
    private final TeamQuestionPacket packet = packet();

    @Test
    void shouldAcceptAnAnswerThatCitesAResultOfThePacket() {
        var checked = check(reply("The route has only stairs, so a step-free way is missing.", false, observation));

        assertThat(checked).isInstanceOfSatisfying(Accepted.class, accepted -> {
            assertThat(accepted.citations()).containsExactly(observation);
            assertThat(accepted.cannotSay()).isFalse();
            assertThat(accepted.toString()).doesNotContain("stairs");
        });
    }

    @Test
    void shouldAcceptAnAnswerThatCannotSayAndCitesNothing() {
        assertThat(check(reply("The review does not say why.", true)))
                .isEqualTo(new Accepted("The review does not say why.", List.of(), true));
    }

    @Test
    void shouldRefuseAnAnswerThatCannotSayButCitesAResult() {
        assertThat(check(reply("The review does not say why.", true, observation)))
                .isEqualTo(new Refused(Reason.MALFORMED));
    }

    @Test
    void shouldRefuseAnAnswerAboutTheWorkWithoutACitation() {
        assertThat(check(reply("Everything is fine.", false))).isEqualTo(new Refused(Reason.NO_CITATION));
    }

    /** Only a result that the packet read is cited: never the question, an earlier message or an unknown row. */
    @Test
    void shouldRefuseACitationOfARowThatIsNotAResultOfThePacket() {
        for (UUID cited : List.of(UUID.randomUUID(), question, earlier, review)) {
            assertThat(check(reply("The route has no fallback.", false, cited)))
                    .isEqualTo(new Refused(Reason.UNKNOWN_CITATION));
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "not json",
                "[]",
                "{\"body\":\"The route.\"}",
                "{\"body\":\"The route.\",\"citations\":[],\"cannotSay\":\"no\"}",
                "{\"body\":7,\"citations\":[],\"cannotSay\":true}",
                "{\"body\":\"   \",\"citations\":[],\"cannotSay\":true}",
                "{\"body\":\"The route.\",\"citations\":[],\"cannotSay\":true,\"choice\":null}"
            })
    void shouldRefuseAReplyOfAnotherShape(String output) {
        assertThat(check(output)).isEqualTo(new Refused(Reason.MALFORMED));
    }

    @Test
    void shouldRefuseABodyOverTheLimit() {
        assertThat(check(reply("a".repeat(TeamQuestionReply.MAX_BODY + 1), true)))
                .isEqualTo(new Refused(Reason.MALFORMED));
        assertThat(check(reply("a".repeat(TeamQuestionReply.MAX_BODY), true))).isInstanceOf(Accepted.class);
    }

    /** Every current member reads the answer, so it names none of them, also when the question asks it to. */
    @ParameterizedTest
    @ValueSource(strings = {"Alex Morgan forgot the fallback.", "alex-m forgot the fallback.", "Ask Jo about it."})
    void shouldRefuseAnAnswerThatNamesAMember(String body) {
        assertThat(check(reply(body, false, observation))).isEqualTo(new Refused(Reason.MEMBER_NAME));
    }

    @ParameterizedTest
    @ValueSource(strings = {"This route would score low.", "The plan is graded as weak."})
    void shouldRefuseAnAnswerThatGrades(String body) {
        assertThat(check(reply(body, false, observation))).isEqualTo(new Refused(Reason.GRADE_WORD));
    }

    /** Only the team says that it agreed or that a matter is settled, in its own decisions. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "The team agreed to keep the stairs.",
                "The team has decided on stairs.",
                "You all decided on stairs.",
                "There is consensus on the route.",
                "The route question is settled.",
                "The fallback has been resolved."
            })
    void shouldRefuseAnAnswerThatClaimsTheTeamConcluded(String body) {
        assertThat(check(reply(body, false, observation))).isEqualTo(new Refused(Reason.UNEARNED_CONCLUSION));
    }

    @Test
    void shouldAcceptAnAnswerThatLeavesTheDecisionToTheTeam() {
        assertThat(check(reply("The team could decide on a fallback for the stairs.", false, observation)))
                .isInstanceOf(Accepted.class);
    }

    /**
     * The answer rests on every row that the call read, in the packet's order. It cites the question and the cited
     * result; an earlier message that it read is a source that it does not cite.
     */
    @Test
    void shouldPostAnAnswerThatCitesTheQuestionAndTheCitedResult() {
        var accepted = (Accepted) check(reply("The route has only stairs.", false, observation));
        UUID request = UUID.randomUUID();

        TeamPost post = TeamQuestionReply.post(team, review, request, packet, accepted);

        assertThat(post.kind()).isEqualTo(TeamMessageKind.ANSWER);
        assertThat(post.requestId()).isEqualTo(request);
        assertThat(post.reviewId()).isEqualTo(review);
        assertThat(post.sources())
                .extracting(TeamPost.Source::kind, TeamPost.Source::id, TeamPost.Source::cited)
                .contains(
                        tuple(TeamMessageSourceKind.MESSAGE, question, true),
                        tuple(TeamMessageSourceKind.MESSAGE, earlier, false),
                        tuple(TeamMessageSourceKind.RESULT, observation, true));
        assertThat(post.sources()).extracting(TeamPost.Source::ordinal).isSorted();
    }

    /** A post that does not cite the result still rests on it, uncited. */
    @Test
    void shouldPostAnAnswerThatCannotSayWithTheResultUncited() {
        var accepted = (Accepted) check(reply("The review does not say why.", true));

        TeamPost post = TeamQuestionReply.post(team, review, UUID.randomUUID(), packet, accepted);

        assertThat(post.sources())
                .filteredOn(source -> source.kind() == TeamMessageSourceKind.RESULT)
                .allSatisfy(source -> assertThat(source.cited()).isFalse());
        assertThat(post.sources())
                .filteredOn(source -> source.id().equals(question))
                .singleElement()
                .satisfies(source -> assertThat(source.cited()).isTrue());
    }

    /** The review's version is one source, read with the review's cause and with each result of the version. */
    @Test
    void shouldReadTheReviewsVersionOnceWithTheReviewAndItsResults() {
        assertThat(packet.sources())
                .filteredOn(source -> source.kind() == BasisKind.VERSION)
                .singleElement()
                .satisfies(source -> {
                    assertThat(source.id()).isEqualTo(version);
                    assertThat(source.readWith()).contains(review, observation);
                });
    }

    /**
     * An answer that reads none of the review's results still reads the review, so it rests on the review's version
     * beside it: the store refuses a review source without that version, and the version's end redacts the answer.
     */
    @Test
    void shouldRestAnAnswerThatReadsNoResultOnTheReviewsVersion() {
        var input = new TeamSealPacket.Input(
                team.workspaceId(),
                team.teamId(),
                review,
                SEALED,
                List.of(),
                null,
                List.of(),
                Set.of(),
                List.of(),
                new TeamSealReply.MemberNames(Set.of(), Set.of()),
                Map.of());
        var asked = new TeamQuestions.Question(
                review, UUID.randomUUID(), question, 2, 7L, "Why a fallback?", SEALED.plusSeconds(60));
        var bare = switch (TeamQuestionPacket.fit(mapper, input, version, asked, List.of())) {
            case TeamQuestionPacket.Fitted fitted -> fitted.packet();
            case TeamQuestionPacket.TooLarge _ -> throw new AssertionError("The packet fits");
        };
        var accepted =
                (Accepted) TeamQuestionReply.check(mapper, reply("The review does not say why.", true), bare, MEMBERS);

        TeamPost post = TeamQuestionReply.post(team, review, UUID.randomUUID(), bare, accepted);

        assertThat(post.sources())
                .extracting(TeamPost.Source::kind, TeamPost.Source::id)
                .contains(
                        tuple(TeamMessageSourceKind.REVIEW, review),
                        tuple(TeamMessageSourceKind.VERSION, version),
                        tuple(TeamMessageSourceKind.MESSAGE, question));
    }

    /** The question reaches the call as a member's words, without the asker's account. */
    @Test
    void shouldGiveTheModelTheQuestionAsAMembersWordsWithoutTheAsker() {
        var texts = packet.items().stream().map(item -> item.text()).toList();

        assertThat(texts)
                .anySatisfy(text -> assertThat(text).contains("a member").contains("Why a fallback?"));
        assertThat(texts).noneSatisfy(text -> assertThat(text).contains("\"asker"));
    }

    private TeamQuestionReply.Checked check(String output) {
        return TeamQuestionReply.check(mapper, output, packet, MEMBERS);
    }

    private String reply(String body, boolean cannotSay, UUID... cited) {
        var reply = mapper.createObjectNode();
        reply.put("body", body);
        var citations = reply.putArray("citations");
        Arrays.stream(cited).forEach(id -> citations.add(id.toString()));
        reply.put("cannotSay", cannotSay);
        return mapper.writeValueAsString(reply);
    }

    private TeamQuestionPacket packet() {
        var row = result(observation, 3, ResultOutcome.NOT_MET, "The route has no fallback", version, SEALED);
        var input = new TeamSealPacket.Input(
                team.workspaceId(),
                team.teamId(),
                review,
                SEALED,
                List.of(row),
                null,
                List.of(),
                Set.of(),
                List.of(),
                new TeamSealReply.MemberNames(Set.of(), Set.of()),
                Map.of());
        UUID thread = UUID.randomUUID();
        var asked =
                new TeamQuestions.Question(review, thread, question, 2, 7L, "Why a fallback?", SEALED.plusSeconds(60));
        var before = List.of(new TeamQuestions.Earlier(earlier, 1, true, "We chose the stairs.", SEALED));
        return switch (TeamQuestionPacket.fit(mapper, input, version, asked, before)) {
            case TeamQuestionPacket.Fitted fitted -> fitted.packet();
            case TeamQuestionPacket.TooLarge _ -> throw new AssertionError("The packet fits");
        };
    }
}
