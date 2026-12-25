package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.Problem;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Accepted;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedTeamResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The CI fixture of TEAM-PROOF "4-5 CI" (RV3 V55), with scripted replies and no model. Configured, observed and
 * enforced are three practices. The merge rule was never captured, so enforcement is unknown on both versions,
 * never failed. Passing runs are never evidence of enforcement.
 */
@Tag("unit")
class TeamCiLoopTest {
    private static final long CONFIGURED = 11;
    private static final long OBSERVED = 12;
    private static final long ENFORCED = 13;
    private static final String NOTE = "We will make the test job required before merge, because tests run only after"
            + " merge. Next review: look for the branch rule or an explicit unknown.";
    private static final Instant START = Instant.parse("2026-12-01T09:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID v1 = UUID.randomUUID();
    private final UUID v2 = UUID.randomUUID();
    private final UUID required = UUID.randomUUID();
    private final UUID configuredV2 = UUID.randomUUID();
    private final UUID observedV2 = UUID.randomUUID();
    private final UUID enforcedV2 = UUID.randomUUID();
    private final TeamDecisionReads.Head decision = new TeamDecisionReads.Head(
            UUID.randomUUID(),
            UUID.randomUUID(),
            ENFORCED,
            "key:test-required",
            v1,
            TeamDecisionReads.State.OPEN,
            NOTE,
            START);

    private List<SealedTeamResult> onV1;
    private List<SealedTeamResult> onV2;

    @BeforeEach
    void seed() {
        var first = TeamReviewFixtures.board(mapper, "ci-v1.json");
        var second = TeamReviewFixtures.board(mapper, "ci-v2.json");
        // A missing source is unknown: both boards say so for the merge rule, so enforcement is undetermined.
        assertThat(TeamReviewFixtures.notes(first, "c-test-required")).isEqualTo("Unknown: no merge rule was captured");
        assertThat(TeamReviewFixtures.notes(second, "c-test-required"))
                .isEqualTo("Unknown: no merge rule was captured");
        assertThat(TeamReviewFixtures.notes(first, "c-test-trigger")).contains("after a push to the main branch");
        assertThat(TeamReviewFixtures.notes(second, "c-test-trigger")).contains("on each pull request");
        var at = START.plusSeconds(60);
        onV1 = List.of(
                result(
                        UUID.randomUUID(),
                        CONFIGURED,
                        ResultOutcome.NOT_MET,
                        "Tests run only after merge",
                        v1,
                        at,
                        List.of(new Problem(
                                UUID.randomUUID(), "key:test-trigger", "Tests run only after merge", null))),
                result(UUID.randomUUID(), OBSERVED, ResultOutcome.MET, "Recent runs passed", v1, at, List.of()),
                enforced(UUID.randomUUID(), required, v1, at));
        var later = START.plusSeconds(3600);
        onV2 = List.of(
                result(
                        configuredV2,
                        CONFIGURED,
                        ResultOutcome.MET,
                        "Tests run on each pull request",
                        v2,
                        later,
                        List.of()),
                result(
                        observedV2,
                        OBSERVED,
                        ResultOutcome.MET,
                        "Recent pull request runs passed",
                        v2,
                        later,
                        List.of()),
                enforced(enforcedV2, UUID.randomUUID(), v2, later));
    }

    /** v1: the one choice is on the enforced problem, whose result is undetermined and names a next step. */
    @Test
    void shouldOfferTheChoiceOnTheUndeterminedEnforcement() {
        var packet = packet(onV1, List.of());

        assertThat(onV1.get(2).result().candidate().outcome()).isEqualTo(ResultOutcome.COULD_NOT_DETERMINE);
        assertThat(TeamChoices.of(packet, List.of())).singleElement().satisfies(candidate -> {
            assertThat(candidate.problemId()).isEqualTo(required);
            assertThat(candidate.practiceId()).isEqualTo(ENFORCED);
        });
    }

    /** v2: configured and observed changed; enforcement stays uncertain. Each conclusion stands alone. */
    @Test
    void shouldAcceptAChangeShownForConfiguredAndObservedAndUncertainForEnforced() {
        var packet = packet(onV2, List.of(decision));

        var shown = revisit(
                "CHANGE_SHOWN",
                "Tests now run on each pull request, and recent runs passed.",
                configuredV2,
                observedV2);
        assertThat(check(packet, shown))
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.revisits())
                                .singleElement()
                                .extracting(TeamSealLoop.Revisit::conclusion)
                                .isEqualTo(TeamPost.Conclusion.CHANGE_SHOWN));
        var uncertain = revisit("STILL_UNCERTAIN", "No merge rule was captured, so it is unknown.", enforcedV2);
        assertThat(check(packet, uncertain))
                .isInstanceOfSatisfying(
                        Accepted.class,
                        accepted -> assertThat(accepted.refusedRevisits()).isEmpty());
    }

    /** No fully evidenced revisit on v2: the decision's own practice has no met result, whatever the parts cite. */
    @Test
    void shouldRefuseEveryFullyEvidencedRevisitOnV2() {
        var packet = packet(onV2, List.of(decision));

        // The "required" part cites the passing runs: passing runs are never branch enforcement.
        var passingRuns = revisit("FULLY_EVIDENCED", "The job is now required.", observedV2);
        var parts = passingRuns.putArray("parts");
        parts.addObject()
                .put("text", "We will make the test job required before merge, because tests run only after merge.")
                .put("citation", observedV2.toString());
        parts.addObject()
                .put("text", "Next review: look for the branch rule or an explicit unknown.")
                .put("citation", configuredV2.toString());
        assertThat(refusals(packet, passingRuns)).containsExactly(Reason.UNEARNED_CONCLUSION);

        var resolved =
                revisit("CHANGE_SHOWN", "Tests run on each pull request, so the merge rule is fixed.", configuredV2);
        assertThat(refusals(packet, resolved)).containsExactly(Reason.UNEARNED_CONCLUSION);
    }

    /** Nothing names a person: no row carries who submitted, and the packet sends no developer. */
    @Test
    void shouldAttributeNothingToAPerson() {
        var packet = packet(onV2, List.of(decision));

        assertThat(onV2)
                .allSatisfy(row ->
                        assertThat(row.result().candidate().developerId()).isNull());
        assertThat(packet.items())
                .allSatisfy(item -> assertThat(item.text())
                        .doesNotContain("developer")
                        .doesNotContain("submitted")
                        .doesNotContain("decided_by"));
    }

    private SealedTeamResult enforced(UUID id, UUID problem, UUID version, Instant at) {
        return result(
                id,
                ENFORCED,
                ResultOutcome.COULD_NOT_DETERMINE,
                "Unknown: no merge rule was captured",
                version,
                at,
                List.of(new Problem(
                        problem,
                        "key:test-required",
                        "Unknown whether the test job is required",
                        "Make the test job required before merge, or move the tests before merge")));
    }

    private List<Reason> refusals(TeamSealPacket packet, ObjectNode revisit) {
        var checked = check(packet, revisit);
        assertThat(checked).isInstanceOf(Accepted.class);
        return ((Accepted) checked)
                .refusedRevisits().stream()
                        .map(TeamSealLoop.RevisitRefusal::reason)
                        .toList();
    }

    private TeamSealReply.Checked check(TeamSealPacket packet, ObjectNode revisit) {
        var reply = mapper.createObjectNode().put("body", "The test job runs on each pull request.");
        reply.putArray("citations").add(configuredV2.toString());
        reply.putNull("choice");
        reply.putArray("revisits").add(revisit);
        return TeamSealReply.check(
                mapper,
                mapper.writeValueAsString(reply),
                packet,
                List.of(),
                new TeamSealReply.MemberNames(Set.of("Alex Morgan"), Set.of()));
    }

    private ObjectNode revisit(String conclusion, String statement, UUID... citations) {
        var revisit = mapper.createObjectNode()
                .put("decision", decision.id().toString())
                .put("conclusion", conclusion)
                .put("statement", statement);
        var cited = revisit.putArray("citations");
        for (var citation : citations) cited.add(citation.toString());
        revisit.putArray("parts");
        return revisit;
    }

    private TeamSealPacket packet(List<SealedTeamResult> current, List<TeamDecisionReads.Head> decisions) {
        return TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        41,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        current.getFirst().recordedAt(),
                        current,
                        null,
                        decisions,
                        Set.of(),
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of()),
                        Map.of()));
    }
}
