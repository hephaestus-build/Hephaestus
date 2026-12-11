package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads.SealedTeamResult;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** The seal post that a checked reply becomes (RV3 V24, V30, § 5.2). */
@Tag("unit")
class TeamSealPostTest {
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");
    private static final ReviewScope.Team TEAM = new ReviewScope.Team(41, UUID.randomUUID());

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID review = UUID.randomUUID();
    private final UUID request = UUID.randomUUID();
    private final SealedTeamResult route =
            result(3, ResultOutcome.NOT_MET, "The route has no fallback", UUID.randomUUID(), SEALED);
    private final SealedTeamResult labels =
            result(4, ResultOutcome.MET, "The labels are clear", route.versionId(), SEALED);
    private final SealedTeamResult earlier =
            result(3, ResultOutcome.NOT_MET, "The route is unclear", UUID.randomUUID(), SEALED.minusSeconds(86_400));

    /** Every row the call read is a source at the packet's ordinal, so redacting any of them redacts the post. */
    @Test
    void shouldRestOnEveryRowThatTheCallReadAtItsOrdinal() {
        var packet = packet();

        var post = TeamSealPost.of(
                TEAM, review, request, packet, reply(route.result().id()));

        assertThat(post.sources())
                .extracting(TeamPost.Source::ordinal, TeamPost.Source::kind, TeamPost.Source::id)
                .containsExactlyElementsOf(packet.sources().stream()
                        .map(source -> tuple(
                                source.ordinal(),
                                TeamMessageSourceKind.valueOf(source.kind().name()),
                                source.id()))
                        .toList());
        assertThat(post.sources()).allSatisfy(source -> {
            assertThat(source.revision()).isEqualTo(TeamSealPacket.REVISION);
            assertThat(source.anchor()).isNull();
        });
        assertThat(post.kind()).isEqualTo(TeamMessageKind.REVIEW_FEEDBACK);
        assertThat(post.requestId()).isEqualTo(request);
        assertThat(post.reviewId()).isEqualTo(review);
        assertThat(post.content()).isEqualTo(new TeamPost.Composed("The route has no fallback.", null, List.of()));
    }

    /** V24: the post cites what the reply cites and nothing else; the earlier review is cited only when named. */
    @Test
    void shouldCiteOnlyTheResultsThatTheReplyCites() {
        var post = TeamSealPost.of(
                TEAM,
                review,
                request,
                packet(),
                reply(route.result().id(), earlier.result().id()));

        assertThat(post.sources())
                .filteredOn(TeamPost.Source::cited)
                .extracting(TeamPost.Source::kind, TeamPost.Source::id)
                .containsExactly(
                        tuple(TeamMessageSourceKind.RESULT, route.result().id()),
                        tuple(TeamMessageSourceKind.RESULT, earlier.result().id()));
    }

    @Test
    void shouldRefuseACitationThatThePacketDidNotRead() {
        var reply = reply(UUID.randomUUID());

        assertThatThrownBy(() -> TeamSealPost.of(TEAM, review, request, packet(), reply))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** V50, V52: the choice point and each revisit cite by the ordinals of the packet's sources. */
    @Test
    void shouldCarryTheChoicePointAndEachRevisitWithTheirCitationsAsOrdinals() {
        var packet = packet();
        var problem = route.result().problems().getFirst();
        var choice = new TeamSealLoop.ChoicePoint(
                new TeamChoices.Candidate(problem.id(), route.result().id(), 3, "route-fallback"),
                List.of(new TeamPost.Option("retry", "Retry once"), new TeamPost.Option("skip", "Skip the step")),
                List.of(route.result().id()));
        var decision = new TeamDecisionReads.Head(
                UUID.randomUUID(),
                UUID.randomUUID(),
                4,
                "labels",
                earlier.versionId(),
                TeamDecisionReads.State.OPEN,
                null,
                SEALED.minusSeconds(3600));
        var revisit = new TeamSealLoop.Revisit(
                decision,
                TeamPost.Conclusion.CHANGE_SHOWN,
                "The labels now read clearly.",
                List.of(labels.result().id()));
        var reply = new TeamSealReply.Accepted(
                "The route has no fallback.",
                List.of(route.result().id()),
                choice,
                List.of(revisit),
                List.of(),
                List.of());

        var post = TeamSealPost.of(TEAM, review, request, packet, reply);

        int routeOrdinal = ordinalOf(packet, route.result().id());
        int labelsOrdinal = ordinalOf(packet, labels.result().id());
        assertThat(post.content()).isInstanceOfSatisfying(TeamPost.Composed.class, composed -> {
            assertThat(composed.choice()).isNotNull();
            assertThat(composed.choice().problemId()).isEqualTo(problem.id());
            assertThat(composed.choice().citationOrdinals()).containsExactly(routeOrdinal);
            assertThat(composed.revisits()).singleElement().satisfies(each -> {
                assertThat(each.decisionId()).isEqualTo(decision.rootId());
                assertThat(each.decisionRecordId()).isEqualTo(decision.id());
                assertThat(each.citationOrdinals()).containsExactly(labelsOrdinal);
            });
        });
        assertThat(post.sources())
                .filteredOn(TeamPost.Source::cited)
                .extracting(TeamPost.Source::ordinal)
                .containsExactlyInAnyOrder(routeOrdinal, labelsOrdinal);
    }

    private static int ordinalOf(TeamSealPacket packet, UUID result) {
        return packet.sources().stream()
                .filter(source -> source.id().equals(result))
                .findFirst()
                .orElseThrow()
                .ordinal();
    }

    private static TeamSealReply.Accepted reply(UUID... citations) {
        return new TeamSealReply.Accepted(
                "The route has no fallback.", List.of(citations), null, List.of(), List.of(), List.of());
    }

    private TeamSealPacket packet() {
        return TeamSealPacket.of(
                mapper,
                new TeamSealPacket.Input(
                        TEAM.workspaceId(),
                        TEAM.teamId(),
                        review,
                        SEALED,
                        List.of(route, labels),
                        new PreviousTeamReview(UUID.randomUUID(), earlier.recordedAt(), List.of(earlier)),
                        List.of(),
                        Set.of(),
                        List.of()));
    }
}
