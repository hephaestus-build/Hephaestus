package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.Problem;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Refused;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Path;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Rule;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads.SealedTeamResult;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
                .isEqualTo(malformed(Path.CHOICE, Rule.UNKNOWN_KEY));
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
                .isEqualTo(malformed(Path.REVISIT_DECISION, Rule.DUPLICATE));
    }

    /**
     * A malformed choice, or revisits that do not name their decision once, refuse the whole reply. The refusal names
     * the schema path and the rule, never a key that the model chose. A choice is changed on v1, which offers one, and
     * a revisit on v2, where the decision is due.
     */
    @ParameterizedTest
    @MethodSource("wholeReplyShapes")
    void shouldRefuseTheReplyWithThePathAndRuleOfAMalformedChoiceOrRevisits(
            Path path, Rule rule, Consumer<ObjectNode> change) {
        boolean ofChoice = path.part() == ReplyShape.Part.CHOICE;
        var packet = ofChoice ? packet(onV1, List.of()) : packet(onV2, List.of(decision));
        var reply = ofChoice
                ? reply(packet, choice(route, v1Result), revisits())
                : reply(packet, null, revisits(revisit("CHANGE_SHOWN", "The route is documented.", v2Result)));
        change.accept(reply);

        assertThat(TeamSealReply.check(
                        mapper,
                        mapper.writeValueAsString(reply),
                        packet,
                        TeamChoices.of(packet, List.of()),
                        new TeamSealReply.MemberNames(Set.of(), Set.of())))
                .isEqualTo(malformed(path, rule));
    }

    static Stream<Arguments> wholeReplyShapes() {
        return Stream.of(
                shape(Path.CHOICE, Rule.WRONG_TYPE, "choice is text", reply -> reply.put("choice", "verify")),
                shape(
                        Path.CHOICE,
                        Rule.MISSING_KEY,
                        "no citations",
                        reply -> choiceOf(reply).remove("citations")),
                shape(
                        Path.CHOICE,
                        Rule.UNKNOWN_KEY,
                        "an extra key beside a missing one",
                        reply -> choiceOf(reply).put("note", "x").remove("citations")),
                shape(
                        Path.CHOICE_PROBLEM,
                        Rule.WRONG_FORM,
                        "problem is no id",
                        reply -> choiceOf(reply).put("problem", "route")),
                shape(
                        Path.CHOICE_OPTIONS,
                        Rule.WRONG_TYPE,
                        "options is text",
                        reply -> choiceOf(reply).put("options", "verify")),
                shape(
                        Path.CHOICE_OPTIONS,
                        Rule.OUT_OF_RANGE,
                        "one option",
                        reply -> choiceOf(reply).withArray("options").remove(1)),
                shape(Path.CHOICE_OPTIONS, Rule.OUT_OF_RANGE, "four options", reply -> {
                    var options = choiceOf(reply).withArray("options");
                    options.addObject().put("id", "third").put("text", "A third way");
                    options.addObject().put("id", "fourth").put("text", "A fourth way");
                }),
                shape(
                        Path.CHOICE_OPTION,
                        Rule.WRONG_TYPE,
                        "options are text",
                        reply -> choiceOf(reply)
                                .putArray("options")
                                .add("verify")
                                .add("compare")),
                shape(
                        Path.CHOICE_OPTION,
                        Rule.UNKNOWN_KEY,
                        "an extra key",
                        reply -> option(reply, 0).put("note", "x")),
                shape(
                        Path.CHOICE_OPTION,
                        Rule.MISSING_KEY,
                        "no text",
                        reply -> option(reply, 0).remove("text")),
                shape(
                        Path.CHOICE_OPTION_ID,
                        Rule.WRONG_TYPE,
                        "id is a number",
                        reply -> option(reply, 0).put("id", 7)),
                shape(
                        Path.CHOICE_OPTION_ID,
                        Rule.WRONG_FORM,
                        "id in capitals",
                        reply -> option(reply, 0).put("id", "Verify")),
                shape(
                        Path.CHOICE_OPTION_ID,
                        Rule.DUPLICATE,
                        "the same id twice",
                        reply -> option(reply, 1).put("id", "verify")),
                shape(
                        Path.CHOICE_OPTION_TEXT,
                        Rule.WRONG_TYPE,
                        "text is a number",
                        reply -> option(reply, 0).put("text", 7)),
                shape(
                        Path.CHOICE_OPTION_TEXT,
                        Rule.WRONG_FORM,
                        "blank text",
                        reply -> option(reply, 0).put("text", "   ")),
                shape(
                        Path.CHOICE_OPTION_TEXT,
                        Rule.OUT_OF_RANGE,
                        "text past its bound",
                        reply -> option(reply, 0).put("text", "a".repeat(TeamSealLoop.MAX_OPTION + 1))),
                shape(
                        Path.CHOICE_CITATIONS,
                        Rule.WRONG_TYPE,
                        "citations are text",
                        reply -> choiceOf(reply).put("citations", "route")),
                shape(
                        Path.CHOICE_CITATIONS,
                        Rule.WRONG_FORM,
                        "a citation is no id",
                        reply -> choiceOf(reply).putArray("citations").add("route")),
                shape(
                        Path.CHOICE_CITATIONS,
                        Rule.OUT_OF_RANGE,
                        "too many citations",
                        reply -> tooMany(choiceOf(reply).putArray("citations"))),
                shape(Path.REVISITS, Rule.WRONG_TYPE, "revisits are an object", reply -> reply.putObject("revisits")),
                shape(
                        Path.REVISIT,
                        Rule.WRONG_TYPE,
                        "a revisit is text",
                        reply -> reply.putArray("revisits").add("revisit")),
                shape(
                        Path.REVISIT,
                        Rule.MISSING_KEY,
                        "no decision",
                        reply -> revisitOf(reply).remove("decision")),
                shape(
                        Path.REVISIT_DECISION,
                        Rule.WRONG_FORM,
                        "decision is no id",
                        reply -> revisitOf(reply).put("decision", "return-route")),
                shape(
                        Path.REVISIT_DECISION,
                        Rule.DUPLICATE,
                        "the same decision twice",
                        reply ->
                                reply.withArray("revisits").add(revisitOf(reply).deepCopy())));
    }

    /**
     * A malformed revisit of a due decision is left out alone, and the post goes on without it (V53). The refusal names
     * the schema path and the rule. Its parts are allowed only on a fully evidenced conclusion.
     */
    @ParameterizedTest
    @MethodSource("revisitShapes")
    void shouldLeaveOutAMalformedRevisitWithItsPathAndRule(Path path, Rule rule, Consumer<ObjectNode> change) {
        var packet = packet(onV2, List.of(decision));
        var reply = reply(packet, null, revisits(revisit("CHANGE_SHOWN", "The route is documented.", v2Result)));
        change.accept(reply);

        assertThat(TeamSealReply.check(
                        mapper,
                        mapper.writeValueAsString(reply),
                        packet,
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of())))
                .isInstanceOfSatisfying(Accepted.class, accepted -> {
                    assertThat(accepted.revisits()).isEmpty();
                    assertThat(accepted.refusedRevisits())
                            .containsExactly(new TeamSealLoop.RevisitRefusal(
                                    decision.id(), Reason.MALFORMED, new ReplyShape(path, rule)));
                });
    }

    static Stream<Arguments> revisitShapes() {
        return Stream.of(
                shape(
                        Path.REVISIT,
                        Rule.UNKNOWN_KEY,
                        "a drafted note",
                        reply -> revisitOf(reply).put("draftNote", "We will check the route.")),
                shape(
                        Path.REVISIT,
                        Rule.MISSING_KEY,
                        "no parts",
                        reply -> revisitOf(reply).remove("parts")),
                shape(
                        Path.REVISIT_CITATIONS,
                        Rule.WRONG_TYPE,
                        "citations are text",
                        reply -> revisitOf(reply).put("citations", "route")),
                shape(
                        Path.REVISIT_CITATIONS,
                        Rule.WRONG_FORM,
                        "a citation is no id",
                        reply -> revisitOf(reply).putArray("citations").add("route")),
                shape(
                        Path.REVISIT_CITATIONS,
                        Rule.OUT_OF_RANGE,
                        "too many citations",
                        reply -> tooMany(revisitOf(reply).putArray("citations"))),
                shape(
                        Path.REVISIT_CONCLUSION,
                        Rule.UNKNOWN_VALUE,
                        "an unknown conclusion",
                        reply -> revisitOf(reply).put("conclusion", "RESOLVED")),
                shape(
                        Path.REVISIT_STATEMENT,
                        Rule.WRONG_TYPE,
                        "statement is a number",
                        reply -> revisitOf(reply).put("statement", 7)),
                shape(
                        Path.REVISIT_STATEMENT,
                        Rule.WRONG_FORM,
                        "blank statement",
                        reply -> revisitOf(reply).put("statement", "   ")),
                shape(
                        Path.REVISIT_STATEMENT,
                        Rule.OUT_OF_RANGE,
                        "statement past its bound",
                        reply -> revisitOf(reply).put("statement", "a".repeat(TeamSealLoop.MAX_STATEMENT + 1))),
                shape(
                        Path.REVISIT_PARTS,
                        Rule.WRONG_TYPE,
                        "parts are text",
                        reply -> revisitOf(reply).put("parts", "route")),
                shape(
                        Path.REVISIT_PARTS,
                        Rule.NOT_ALLOWED,
                        "parts on a change shown",
                        reply -> revisitOf(reply)
                                .withArray("parts")
                                .addObject()
                                .put("text", "The route is documented.")
                                .put("citation", UUID.randomUUID().toString())));
    }

    private static Arguments shape(Path path, Rule rule, String name, Consumer<ObjectNode> change) {
        return Arguments.of(path, rule, Named.of(name, change));
    }

    private static ObjectNode choiceOf(ObjectNode reply) {
        return reply.withObject("choice");
    }

    private static ObjectNode option(ObjectNode reply, int index) {
        return (ObjectNode) choiceOf(reply).withArray("options").get(index);
    }

    private static ObjectNode revisitOf(ObjectNode reply) {
        return (ObjectNode) reply.withArray("revisits").get(0);
    }

    /** One citation more than a list of ids may hold, each a canonical id. */
    private static void tooMany(ArrayNode citations) {
        for (int each = 0; each <= TeamSealReply.MAX_CITATIONS; each++) {
            citations.add(UUID.randomUUID().toString());
        }
    }

    private static Refused malformed(Path path, Rule rule) {
        return new Refused(Reason.MALFORMED, new ReplyShape(path, rule));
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
