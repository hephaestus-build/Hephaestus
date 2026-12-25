package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.Problem;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedTeamResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Which problems leave the team a choice (RV3 V50), and when a revisit may say the matter is settled (V52). */
@Tag("unit")
class TeamChoicesTest {
    private static final Instant START = Instant.parse("2026-12-01T09:00:00Z");
    private static final Instant SEALED = START.plusSeconds(3600);

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID version = UUID.randomUUID();

    @Test
    void shouldOfferOnlyAnOpenProblemThatNamesANextStep() {
        var open = problem("key:route", "Check the route");
        var noStep = problem("key:entrance", null);
        var blank = problem("key:sign", " ");
        var unknown = problem("key:ramp", "Measure the ramp");
        var packet = packet(
                List.of(
                        row(1, ResultOutcome.NOT_MET, open, noStep, blank),
                        row(2, ResultOutcome.COULD_NOT_DETERMINE, unknown),
                        row(3, ResultOutcome.MET, problem("key:met", "Nothing to do"))),
                null,
                List.of());

        assertThat(TeamChoices.of(packet, List.of()))
                .extracting(TeamChoices.Candidate::problemId)
                .containsExactly(open.id(), unknown.id());
    }

    @Test
    void shouldOfferNoProblemOfTheEarlierReview() {
        var earlier = row(1, ResultOutcome.NOT_MET, problem("key:route", "Check the route"));
        var packet = packet(
                List.of(row(2, ResultOutcome.MET)),
                new PreviousTeamReview(UUID.randomUUID(), START, List.of(earlier)),
                List.of());

        assertThat(TeamChoices.of(packet, List.of())).isEmpty();
    }

    /** A current decision, or an earlier prompt kept by the store after a redaction (V50b), blocks a second prompt. */
    @Test
    void shouldOfferNoProblemThatADecisionOrAnEarlierChoiceNamesInItsPractice() {
        var decided = problem("key:route", "Check the route");
        var prompted = problem("key:entrance", "Check the entrance");
        var sameIdentityElsewhere = problem("key:route", "Check the route of the other practice");
        var packet = packet(
                List.of(
                        row(1, ResultOutcome.NOT_MET, decided, prompted),
                        row(2, ResultOutcome.NOT_MET, sameIdentityElsewhere)),
                null,
                List.of(head(1, "key:route", "Check the route.")));

        assertThat(TeamChoices.of(packet, List.of(new TeamChoices.Earlier(1, "key:entrance"))))
                .as("identity matches only within one practice")
                .extracting(TeamChoices.Candidate::problemId)
                .containsExactly(sameIdentityElsewhere.id());
    }

    /**
     * Evidence for every sentence of the note: each part quotes a whole sentence from a met result, every sentence is
     * quoted, and the practice is met on the new version. The statement claims the matter is resolved, so a fragment
     * that would let one recurring phrase stand for the whole note is refused.
     */
    @Test
    void shouldAcceptAFullyEvidencedRevisitOnlyWhenEverySentenceIsQuotedWhole() {
        var met = row(1, ResultOutcome.MET);
        var decision = head(1, "key:route", "We will document the route. Next review: look for a route note.");
        var packet = packet(List.of(met), null, List.of(decision));

        assertThat(check(packet, decision, "We will document the route.", "Next review: look for a route note.", met))
                .as("every sentence is quoted whole")
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.revisits())
                                .singleElement()
                                .extracting(TeamSealLoop.Revisit::conclusion)
                                .isEqualTo(TeamPost.Conclusion.FULLY_EVIDENCED));
        assertThat(check(packet, decision, " We will  document the route.", "Next review: look for a route note.", met))
                .as("space around and inside a sentence does not change it")
                .isInstanceOf(Accepted.class);
        assertThat(refusal(check(packet, decision, "We will document the route.", null, met)))
                .as("the second sentence is not quoted")
                .isEqualTo(Reason.UNEARNED_CONCLUSION);
        assertThat(refusal(check(packet, decision, "route", null, met)))
                .as("a word in every sentence is no evidence for the note")
                .isEqualTo(Reason.UNEARNED_CONCLUSION);
        assertThat(refusal(check(packet, decision, "the route", "look for a route note", met)))
                .as("a fragment of each sentence is no evidence for it")
                .isEqualTo(Reason.UNEARNED_CONCLUSION);
        assertThat(refusal(check(
                        packet, decision, "We will document the route.", "Next review: look for a route NOTE.", met)))
                .as("a part quotes the note exactly")
                .isEqualTo(Reason.UNEARNED_CONCLUSION);
    }

    /** A due decision that the budget dropped is not revisited: the post leaves it out, never as a missing revisit. */
    @Test
    void shouldLeaveOutADueDecisionThatTheBudgetDropped() {
        var met = row(1, ResultOutcome.MET);
        var read = head(1, "key:route", "We will check the route.");
        var dropped = head(2, "key:labels", "We will keep the labels. " + "x".repeat(10_000));
        var fit = TeamSealPacket.fit(
                mapper,
                new TeamSealPacket.Input(
                        41,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SEALED,
                        List.of(met),
                        null,
                        List.of(read, dropped),
                        Set.of(),
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of()),
                        Map.of()),
                List.of());

        assertThat(fit).isInstanceOfSatisfying(TeamSealPacket.Fitted.class, fitted -> {
            assertThat(fitted.packet().usable()).containsExactly(read);
            assertThat(fitted.packet().unread()).containsExactly(dropped);
            var reply = mapper.createObjectNode().put("body", "The route is documented.");
            reply.putArray("citations").add(met.result().id().toString());
            reply.putNull("choice");
            reply.putArray("revisits");
            assertThat(TeamSealReply.check(
                            mapper,
                            mapper.writeValueAsString(reply),
                            fitted.packet(),
                            List.of(),
                            new TeamSealReply.MemberNames(Set.of(), Set.of())))
                    .isInstanceOfSatisfying(
                            Accepted.class,
                            accepted -> assertThat(accepted.refusedRevisits())
                                    .containsExactlyInAnyOrder(
                                            new TeamSealLoop.RevisitRefusal(read.id(), Reason.MISSING),
                                            new TeamSealLoop.RevisitRefusal(dropped.id(), Reason.LEFT_OUT)));
        });
    }

    /** A note with no sentence, as the stored column allows, has nothing to evidence. */
    @Test
    void shouldRefuseAFullyEvidencedRevisitOfADecisionWithNoNote() {
        var met = row(1, ResultOutcome.MET);
        var decision = head(1, "key:route", null);
        var packet = packet(List.of(met), null, List.of(decision));

        assertThat(refusal(check(packet, decision, "the route", null, met))).isEqualTo(Reason.UNEARNED_CONCLUSION);
    }

    /**
     * MENTOR-B, 11-30: {@code current} returns every chain head. After the decision's version ends it still names its
     * problem, so it blocks a second prompt, but it is not revisited. After its author is erased it reads the same
     * (only {@code decided_by} goes, which the head never carries), so it is revisited as before.
     */
    @Test
    void shouldBlockButNotRevisitADecisionWhoseVersionEndedAndRevisitOneWhoseAuthorWasErased() {
        var open = problem("key:route", "Check the route");
        var met = row(1, ResultOutcome.MET);
        var ended = head(1, "key:route", "We will check the route.");
        var authorErased = head(2, "key:labels", "We will keep the labels.");
        var packet = packet(
                List.of(row(1, ResultOutcome.NOT_MET, open), met),
                null,
                List.of(ended, authorErased),
                Set.of(ended.versionId()));

        assertThat(TeamChoices.of(packet, List.of()))
                .as("the ended decision still blocks")
                .isEmpty();
        var reply = mapper.createObjectNode().put("body", "The labels are clear.");
        reply.putArray("citations").add(met.result().id().toString());
        reply.putNull("choice");
        reply.putArray("revisits");
        assertThat(TeamSealReply.check(
                        mapper,
                        mapper.writeValueAsString(reply),
                        packet,
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of())))
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.refusedRevisits())
                                .as("only the decision whose version stands is due")
                                .containsExactly(new TeamSealLoop.RevisitRefusal(authorErased.id(), Reason.MISSING)));
        var revisitOfEnded = reply.deepCopy();
        revisitOfEnded
                .withArray("revisits")
                .addObject()
                .put("decision", ended.id().toString())
                .put("conclusion", "STILL_UNCERTAIN")
                .put("statement", "The route is still open.")
                .putArray("citations")
                .add(met.result().id().toString());
        assertThat(TeamSealReply.check(
                        mapper,
                        mapper.writeValueAsString(revisitOfEnded),
                        packet,
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of())))
                .as("a revisit of the ended decision is a revisit of nothing due")
                .isEqualTo(new TeamSealReply.Refused(Reason.UNKNOWN_CITATION));
    }

    private TeamSealReply.Checked check(
            TeamSealPacket packet,
            TeamDecisionReads.Head decision,
            String first,
            @Nullable String second,
            SealedTeamResult evidence) {
        var reply = mapper.createObjectNode().put("body", "The route is documented.");
        reply.putArray("citations").add(evidence.result().id().toString());
        reply.putNull("choice");
        var revisit = reply.putArray("revisits")
                .addObject()
                .put("decision", decision.id().toString())
                .put("conclusion", "FULLY_EVIDENCED")
                .put("statement", "Resolved: the route is documented and a route note is there.");
        revisit.putArray("citations").add(evidence.result().id().toString());
        var parts = revisit.putArray("parts");
        parts.addObject()
                .put("text", first)
                .put("citation", evidence.result().id().toString());
        if (second != null)
            parts.addObject()
                    .put("text", second)
                    .put("citation", evidence.result().id().toString());
        return TeamSealReply.check(
                mapper,
                mapper.writeValueAsString(reply),
                packet,
                List.of(),
                new TeamSealReply.MemberNames(Set.of(), Set.of()));
    }

    private static Reason refusal(TeamSealReply.Checked checked) {
        assertThat(checked).isInstanceOf(Accepted.class);
        return ((Accepted) checked).refusedRevisits().getFirst().reason();
    }

    private TeamDecisionReads.Head head(long practiceId, String identity, @Nullable String note) {
        return new TeamDecisionReads.Head(
                UUID.randomUUID(),
                UUID.randomUUID(),
                practiceId,
                identity,
                UUID.randomUUID(),
                TeamDecisionReads.State.OPEN,
                note,
                START);
    }

    private static Problem problem(String identity, @Nullable String nextStep) {
        return new Problem(UUID.randomUUID(), identity, "Summary of " + identity, nextStep);
    }

    private SealedTeamResult row(long practiceId, ResultOutcome outcome, Problem... problems) {
        return result(
                UUID.randomUUID(), practiceId, outcome, "Result " + practiceId, version, SEALED, List.of(problems));
    }

    private TeamSealPacket packet(
            List<SealedTeamResult> results,
            @Nullable PreviousTeamReview previous,
            List<TeamDecisionReads.Head> decisions) {
        return packet(results, previous, decisions, Set.of());
    }

    private TeamSealPacket packet(
            List<SealedTeamResult> results,
            @Nullable PreviousTeamReview previous,
            List<TeamDecisionReads.Head> decisions,
            Set<UUID> ended) {
        return TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        41,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        SEALED,
                        results,
                        previous,
                        decisions,
                        ended,
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of()),
                        Map.of()));
    }
}
