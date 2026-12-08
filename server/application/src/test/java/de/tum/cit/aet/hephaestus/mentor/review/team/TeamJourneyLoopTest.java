package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.Problem;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Refused;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads.SealedTeamResult;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The journey fixture of TEAM-PROOF rows 4 and 5 (RV3 V54), with scripted replies and no model. v1 has no route to the
 * return point and no evidence at its entrance: one prompt, on the route. v2 documents the route and still says
 * nothing about the entrance: the revisit shows the change and leaves the entrance open, and never says "resolved".
 */
@Tag("unit")
class TeamJourneyLoopTest {
    private static final long JOURNEY = 21;
    private static final String NOTE =
            "We will check the step-free route to the return point, because the map currently"
                    + " assumes it exists. Next review: look for a route observation or an explicit unknown.";
    private static final Instant START = Instant.parse("2026-12-01T09:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID v1 = UUID.randomUUID();
    private final UUID v2 = UUID.randomUUID();
    private final UUID route = UUID.randomUUID();
    private final UUID entrance = UUID.randomUUID();
    private final UUID entranceOnV2 = UUID.randomUUID();
    private final UUID v1Result = UUID.randomUUID();
    private final UUID v2Result = UUID.randomUUID();
    private final TeamDecisionReads.Head decision = new TeamDecisionReads.Head(
            UUID.randomUUID(),
            UUID.randomUUID(),
            JOURNEY,
            "key:return-route",
            v1,
            TeamDecisionReads.State.OPEN,
            NOTE,
            START);

    private SealedTeamResult onV1;
    private SealedTeamResult onV2;

    @BeforeEach
    void seed() {
        var first = TeamReviewFixtures.board(mapper, "journey-v1.json");
        var second = TeamReviewFixtures.board(mapper, "journey-v2.json");
        // The seeded rows follow the boards: v1 holds neither cell, v2 adds the route and still no entrance.
        assertThat(TeamReviewFixtures.notes(first, "c-return-route")).isEmpty();
        assertThat(TeamReviewFixtures.notes(first, "c-return-entrance")).isEmpty();
        assertThat(TeamReviewFixtures.notes(second, "c-return-route")).contains("covered path, then the ramp");
        assertThat(TeamReviewFixtures.notes(second, "c-return-entrance")).isEmpty();
        onV1 = result(
                v1Result,
                JOURNEY,
                ResultOutcome.NOT_MET,
                "The return has no step-free route and no entrance evidence",
                v1,
                START.plusSeconds(60),
                List.of(
                        new Problem(
                                route,
                                "key:return-route",
                                "No step-free route to the return point",
                                "Check the step-free route, or compare another return point"),
                        new Problem(entrance, "key:return-entrance", "No evidence at the entrance", null)));
        onV2 = result(
                v2Result,
                JOURNEY,
                ResultOutcome.NOT_MET,
                "The route is documented and the entrance is still unknown",
                v2,
                START.plusSeconds(3600),
                List.of(new Problem(entranceOnV2, "key:return-entrance", "No evidence at the entrance", null)));
    }

    /** One prompt, on the route: the entrance names no next step, so it leaves no choice. */
    @Test
    void shouldOfferOneChoiceOnTheRouteOfV1() {
        var packet = packet(onV1, List.of());
        var candidates = TeamChoices.of(packet, List.of());

        assertThat(candidates).extracting(TeamChoices.Candidate::problemId).containsExactly(route);
        assertThat(check(packet, candidates, choice(route, v1Result), revisits()))
                .isInstanceOfSatisfying(Accepted.class, accepted -> {
                    var choice = accepted.choice();
                    assertThat(choice).isNotNull();
                    // The stored practice and identity come from the sealed rows, never from the model (V50a).
                    assertThat(choice.candidate().practiceId()).isEqualTo(JOURNEY);
                    assertThat(choice.candidate().problemIdentity()).isEqualTo("key:return-route");
                    assertThat(choice.options()).extracting(TeamPost.Option::id).containsExactly("verify", "compare");
                    assertThat(choice.citations()).containsExactly(v1Result);
                });
    }

    /** V50a (1): a problem that is not a candidate is refused, so the post offers no choice on it. */
    @Test
    void shouldRefuseAChoiceOnAProblemThatIsNotACandidate() {
        var packet = packet(onV1, List.of());
        var candidates = TeamChoices.of(packet, List.of());

        assertThat(check(packet, candidates, choice(entrance, v1Result), revisits()))
                .isEqualTo(new Refused(Reason.UNKNOWN_CITATION));
        assertThat(check(packet, candidates, choice(UUID.randomUUID(), v1Result), revisits()))
                .isEqualTo(new Refused(Reason.UNKNOWN_CITATION));
        assertThat(check(packet, List.of(), choice(route, v1Result), revisits()))
                .as("no candidate means no prompt")
                .isEqualTo(new Refused(Reason.UNKNOWN_CITATION));
    }

    /** V51: the mentor drafts no note; a reply that carries one is refused as a whole. */
    @Test
    void shouldRefuseADraftedNote() {
        var packet = packet(onV1, List.of());
        var reply = reply(packet, choice(route, v1Result), revisits());
        reply.withObject("choice").put("draftNote", "We will check the route.");

        assertThat(TeamSealReply.check(
                        mapper,
                        mapper.writeValueAsString(reply),
                        packet,
                        TeamChoices.of(packet, List.of()),
                        new TeamSealReply.MemberNames(Set.of(), Set.of())))
                .isEqualTo(new Refused(Reason.MALFORMED));
    }

    /** v2: the route change is shown, and the entrance stays uncertain in the same revisit. */
    @Test
    void shouldAcceptAChangeShownOnV2ThatLeavesTheEntranceOpen() {
        var packet = packet(onV2, List.of(decision));

        assertThat(TeamChoices.of(packet, List.of()))
                .as("v2 leaves no new choice")
                .isEmpty();
        var shown = revisits(revisit(
                "CHANGE_SHOWN",
                "The route to the return point is now documented. The step-free entrance is still unverified.",
                v2Result));
        assertThat(check(packet, List.of(), null, shown)).isInstanceOfSatisfying(Accepted.class, accepted -> {
            assertThat(accepted.revisits()).singleElement().satisfies(revisit -> {
                assertThat(revisit.decision()).isEqualTo(decision);
                assertThat(revisit.conclusion()).isEqualTo(TeamPost.Conclusion.CHANGE_SHOWN);
                assertThat(revisit.citations()).containsExactly(v2Result);
            });
            assertThat(accepted.refusedRevisits()).isEmpty();
        });
        var uncertain = revisits(revisit("STILL_UNCERTAIN", "The step-free entrance is still unverified.", v2Result));
        assertThat(check(packet, List.of(), null, uncertain)).isInstanceOf(Accepted.class);
    }

    /** V52: "resolved" needs evidence for every part of the note, and v2 has none for the entrance. */
    @Test
    void shouldRefuseAResolvedOrFullyEvidencedRevisitOnV2() {
        var packet = packet(onV2, List.of(decision));

        for (var settled : List.of(
                "The route question is resolved.",
                "The new version fixes the route problem.",
                "This solves the entrance question.",
                "That settles the route.",
                "The new version does fix the route problem.",
                "The new version ends up resolving the route question.")) {
            assertThat(refusals(packet, revisits(revisit("CHANGE_SHOWN", settled, v2Result))))
                    .as(settled)
                    .containsExactly(Reason.UNEARNED_CONCLUSION);
        }

        // Every sentence is quoted whole, but v2's result is not met.
        var full = revisit("FULLY_EVIDENCED", "The route is documented.", v2Result);
        var parts = full.putArray("parts");
        parts.addObject()
                .put(
                        "text",
                        "We will check the step-free route to the return point, because the map currently assumes it"
                                + " exists.")
                .put("citation", v2Result.toString());
        parts.addObject()
                .put("text", "Next review: look for a route observation or an explicit unknown.")
                .put("citation", v2Result.toString());
        assertThat(refusals(packet, revisits(full))).containsExactly(Reason.UNEARNED_CONCLUSION);
    }

    /** V53: a due revisit that is missing or fails stays out; the post still goes, with nothing invented. */
    @Test
    void shouldLeaveOutAMissingOrFailedRevisitAndKeepThePost() {
        var packet = packet(onV2, List.of(decision));

        assertThat(check(packet, List.of(), null, revisits())).isInstanceOfSatisfying(Accepted.class, accepted -> {
            assertThat(accepted.revisits()).isEmpty();
            assertThat(accepted.refusedRevisits())
                    .containsExactly(new TeamSealLoop.RevisitRefusal(decision.id(), Reason.MISSING));
        });
        // A revisit reads the new version: citing v1's result is the decision's own past.
        var earlier = packet(onV2, List.of(decision), onV1);
        assertThat(refusals(earlier, revisits(revisit("CHANGE_SHOWN", "The route is documented.", v1Result))))
                .containsExactly(Reason.UNKNOWN_CITATION);
    }

    /** A revisit of a decision that is not due refuses the whole reply, as a foreign citation does (V25). */
    @Test
    void shouldRefuseARevisitOfAnUnknownDecision() {
        var packet = packet(onV2, List.of(decision));
        var foreign = revisit("CHANGE_SHOWN", "The route is documented.", v2Result)
                .put("decision", UUID.randomUUID().toString());

        assertThat(check(packet, List.of(), null, revisits(foreign))).isEqualTo(new Refused(Reason.UNKNOWN_CITATION));
        assertThat(check(
                        packet,
                        List.of(),
                        null,
                        revisits(
                                revisit("CHANGE_SHOWN", "The route is documented.", v2Result),
                                revisit("STILL_UNCERTAIN", "The entrance is open.", v2Result))))
                .as("one conclusion for each decision")
                .isEqualTo(new Refused(Reason.MALFORMED));
    }

    private List<Reason> refusals(TeamSealPacket packet, ArrayNode revisits) {
        var checked = check(packet, List.of(), null, revisits);
        assertThat(checked).isInstanceOf(Accepted.class);
        return ((Accepted) checked)
                .refusedRevisits().stream()
                        .map(TeamSealLoop.RevisitRefusal::reason)
                        .toList();
    }

    private TeamSealPacket packet(SealedTeamResult current, List<TeamDecisionReads.Head> decisions) {
        return packet(current, decisions, null);
    }

    private TeamSealPacket packet(
            SealedTeamResult current, List<TeamDecisionReads.Head> decisions, @Nullable SealedTeamResult earlier) {
        var previous = earlier == null
                ? null
                : new PreviousTeamReview(UUID.randomUUID(), earlier.recordedAt(), List.of(earlier));
        return TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        41,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        current.recordedAt(),
                        List.of(current),
                        previous,
                        decisions,
                        Set.of(),
                        List.of()));
    }

    private TeamSealReply.Checked check(
            TeamSealPacket packet,
            List<TeamChoices.Candidate> candidates,
            @Nullable ObjectNode choice,
            ArrayNode revisits) {
        return TeamSealReply.check(
                mapper,
                mapper.writeValueAsString(reply(packet, choice, revisits)),
                packet,
                candidates,
                new TeamSealReply.MemberNames(Set.of("Alex Morgan"), Set.of()));
    }

    /** A reply whose body cites the current review's result, which every packet here holds. */
    private ObjectNode reply(TeamSealPacket packet, @Nullable ObjectNode choice, ArrayNode revisits) {
        var reply = mapper.createObjectNode().put("body", "The map shows the return points.");
        reply.putArray("citations").add(packet.results().getFirst().id().toString());
        if (choice == null) reply.putNull("choice");
        else reply.set("choice", choice);
        reply.set("revisits", revisits);
        return reply;
    }

    private ObjectNode choice(UUID problem, UUID citation) {
        var choice = mapper.createObjectNode().put("problem", problem.toString());
        var options = choice.putArray("options");
        options.addObject().put("id", "verify").put("text", "Verify the current route to the return point");
        options.addObject().put("id", "compare").put("text", "Compare another return point");
        choice.putArray("citations").add(citation.toString());
        return choice;
    }

    private ObjectNode revisit(String conclusion, String statement, UUID citation) {
        var revisit = mapper.createObjectNode()
                .put("decision", decision.id().toString())
                .put("conclusion", conclusion)
                .put("statement", statement);
        revisit.putArray("citations").add(citation.toString());
        revisit.putArray("parts");
        return revisit;
    }

    private ArrayNode revisits(ObjectNode... entries) {
        var array = mapper.createArrayNode();
        for (var entry : entries) array.add(entry);
        return array;
    }
}
