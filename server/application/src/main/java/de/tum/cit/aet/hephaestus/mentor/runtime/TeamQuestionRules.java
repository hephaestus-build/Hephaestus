package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestions;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContentAvailability;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;

/**
 * A member's question in the discussion of a team review (RV3b4). The team owns the request; the asker's account is
 * stamped on it. Its route comes from the workspace's review assignment, as the review's own. The course's team AI
 * rule decides whether a model reads it: the asker's own AI choice is not read.
 *
 * <p>The team must still have access to the review and permission to receive an answer. The asker must have an
 * active account and continuous team membership since the question. The question must still have its words and the
 * reviewed version must stand.
 * It locks the asker's member row and the version, both shared, after the team that the runtime holds: the order that
 * the question's post takes. The answer is written only into the asked review's thread, in the commit.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamQuestionRules implements MentorRequestKindRules {
    private final MentorTeamQuestionRepository questions;
    private final ReviewAuthority authority;
    private final ReviewRouteAdmission routes;
    private final ReviewContentAvailability reviewContent;
    private final ReviewWriteGuard reviewWrites;
    private final ProjectTeams teams;
    private final MentorAuthorization authorization;
    private final TeamQuestions discussion;
    private final TeamQuestionBasis basis;
    private final TeamPlacePosts posts;

    @Override
    public MentorRequest.Kind kind() {
        return MentorRequest.Kind.MESSAGE;
    }

    @Override
    public boolean serves(OwnerKind owner) {
        return owner == OwnerKind.TEAM;
    }

    /** The team's commit holds the review at its position 4 itself. */
    @Override
    public void holdSources(long account, UUID request) {}

    @Override
    public RouteAdmission admit(MentorRequest request, MentorAttempt attempt) {
        @Nullable SealedReviewRef review = sealed(request);
        if (review == null) return new RouteAdmission.Refused("REVIEW_GONE");
        return routes.admitReview(request.owner(), review);
    }

    /**
     * In this order: the review's content still reads, which takes no lock; the team's authority over the review, the
     * team AI rule among it; the asker's member row, shared; the asker's stamp; the question's words; the reviewed
     * version, shared; and, once a route is frozen, whether the review still routes to it. It runs at prepare, at the
     * send fence and at the commit.
     */
    @Override
    public Optional<MentorRequest.EndReason> authorityRefusal(MentorRequest request, MentorAttempt attempt) {
        if (!(request.owner() instanceof ReviewScope.Team team)) {
            throw new IllegalArgumentException("A team question is owned by its team");
        }
        long workspace = team.workspaceId();
        UUID reviewId = reviewOf(request);
        @Nullable SealedReviewRef review = sealed(request);
        if (review == null) return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
        if (!reviewContent.available(workspace, reviewId)) return Optional.of(MentorRequest.EndReason.BASIS_CHANGED);
        var refused = authority.refusal(team, review).map(TeamQuestionRules::end);
        if (refused.isPresent()) return refused;
        var asked =
                questions.questionOf(workspace, team.teamId(), request.getId()).orElse(null);
        if (asked == null) return Optional.of(MentorRequest.EndReason.SOURCE_DELETED);
        var joined = teams.lockCurrentMemberSince(workspace, team.teamId(), asked.getAsker())
                .orElse(null);
        if (joined == null) return Optional.of(MentorRequest.EndReason.OWNER_UNAVAILABLE);
        switch (authorization.recheck(request.scopeStamp(), request.audience())) {
            case CURRENT, GRANT_ENDED -> {}
            case STALE -> {
                return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
            }
            case BUSY -> throw new CannotAcquireLockException("A writer holds the asker's account");
        }
        var question =
                discussion.find(workspace, team.teamId(), asked.getMessage()).orElse(null);
        if (question == null) return Optional.of(MentorRequest.EndReason.SOURCE_DELETED);
        if (joined.isAfter(question.askedAt())) return Optional.of(MentorRequest.EndReason.OWNER_UNAVAILABLE);
        if (reviewWrites.holdsEndedVersion(workspace, reviewId))
            return Optional.of(MentorRequest.EndReason.BASIS_CHANGED);
        @Nullable FrozenRoute route = MentorAttempts.frozen(attempt);
        if (route != null && !routes.routes(request.owner(), review, route))
            return Optional.of(MentorRequest.EndReason.NOT_ADMITTED);
        return Optional.empty();
    }

    /**
     * A question whose review no longer reads fails before its lease: no model call is prepared for it. The read takes
     * no lock, so the claim holds no version before the owner row or a request; the prepare and the commit read again
     * under their locks.
     */
    @Override
    public MentorRequest.@Nullable EndReason refusedBeforeLease(MentorRequest request) {
        if (!(request.owner() instanceof ReviewScope.Team team)) return null;
        return reviewContent.available(team.workspaceId(), reviewOf(request))
                ? null
                : MentorRequest.EndReason.BASIS_CHANGED;
    }

    /** The read of a team question assembles its own packet, in the read transaction. */
    @Override
    public List<ContextPacket.Item> packetItems(MentorRequest request, MentorAttempt attempt) {
        return List.of();
    }

    /** Whether everything that the answer rests on is still read as the call read it. */
    @Override
    public boolean basisCurrent(MentorRequest request, MentorAttempt attempt, Outcome outcome) {
        if (!(outcome instanceof Outcome.TeamAnswered(TeamPost post))) {
            throw new IllegalArgumentException("A team question ends with its answer, not " + outcome);
        }
        if (!(request.owner() instanceof ReviewScope.Team team)
                || post.kind() != TeamMessageKind.ANSWER
                || !post.requestId().equals(request.getId())
                || !post.reviewId().equals(request.getReviewId())
                || post.workspaceId() != team.workspaceId()
                || !post.teamId().equals(team.teamId())) {
            throw new IllegalArgumentException("An answer answers its own request in its own review's thread");
        }
        return stillRead(
                team,
                request.getId(),
                post.reviewId(),
                post.sources().stream()
                        .collect(Collectors.groupingBy(
                                TeamPost.Source::kind, Collectors.mapping(TeamPost.Source::id, Collectors.toSet()))));
    }

    /** {@link #basisCurrent} before a call leaves, over what the call's read recorded. */
    boolean readCurrent(ReviewScope.Team team, UUID requestId, UUID reviewId, List<BasisEdge> read) {
        return stillRead(
                team,
                requestId,
                reviewId,
                read.stream()
                        .collect(Collectors.groupingBy(
                                edge -> TeamMessageSourceKind.valueOf(
                                        edge.kind().name()),
                                Collectors.mapping(edge -> UUID.fromString(edge.refId()), Collectors.toSet()))));
    }

    /** Whether the question still names the review, and whether every row the answer rests on still reads. */
    private boolean stillRead(
            ReviewScope.Team team, UUID requestId, UUID reviewId, Map<TeamMessageSourceKind, Set<UUID>> sources) {
        var asked = questionOf(team, requestId).orElse(null);
        return asked != null && asked.reviewId().equals(reviewId) && basis.current(team, asked, sources);
    }

    /**
     * Writes the answer into the asked review's thread, with the answer only: a fenced or already answered request
     * writes none. The post takes the team, the versions and results among its sources, the thread, then the team
     * redaction lock for the question and the earlier messages; nothing is locked after it.
     */
    @Override
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state) {
        if (!(outcome instanceof Outcome.TeamAnswered(TeamPost post))
                || state != MentorRequest.State.ANSWERED
                || request.getState() == MentorRequest.State.ANSWERED) return;
        switch (posts.post(post)) {
            case TeamPostResult.Written _, TeamPostResult.AlreadyPosted _ -> {}
            case TeamPostResult.Conflict _ ->
                throw new IllegalStateException("The thread of review " + post.reviewId() + " refused the answer");
            case TeamPostResult.Busy _ -> throw new IllegalStateException("A waiting post never answers busy");
        }
    }

    /** A question that settled with no outcome has nothing to write: its thread shows that no answer comes. */
    @Override
    public void settled(MentorRequest request, MentorRequest.State state) {}

    /** The question that a team's request answers. It takes no lock. */
    Optional<TeamQuestionRef> questionOf(ReviewScope.Team team, UUID requestId) {
        return questions
                .questionOf(team.workspaceId(), team.teamId(), requestId)
                .map(asked -> new TeamQuestionRef(
                        asked.getReview(), asked.getAsker(), asked.getThread(), asked.getMessage()));
    }

    /** The sealed review that the question's thread discusses, while the team's event still names its admission. */
    @Nullable
    SealedReviewRef sealed(MentorRequest request) {
        if (!(request.owner() instanceof ReviewScope.Team team)) return null;
        return questions
                .sealedOfReview(team.workspaceId(), team.teamId(), reviewOf(request))
                .flatMap(ReviewKindRules::ref)
                .orElse(null);
    }

    private static UUID reviewOf(MentorRequest request) {
        @Nullable UUID review = request.getReviewId();
        if (review == null) throw new IllegalStateException("A team question names the review that it asks about");
        return review;
    }

    private static MentorRequest.EndReason end(Reason refused) {
        return switch (refused) {
            case TEAM_NOT_ADMITTED -> MentorRequest.EndReason.TEAM_AI_NOT_PERMITTED;
            case TEAM_GONE -> MentorRequest.EndReason.TEAM_UNAVAILABLE;
            default -> MentorRequest.EndReason.AUTHORIZATION_CHANGED;
        };
    }
}
