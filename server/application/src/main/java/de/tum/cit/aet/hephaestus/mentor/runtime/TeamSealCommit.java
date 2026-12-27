package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the commit of a team seal post checks and writes, in the commit's transaction after its CAS (RV3 § 4, the team
 * commit). The REVIEW kind's rules call it for a {@link Outcome.TeamReviewed}.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamSealCommit {
    private final SealedReviewReads reads;
    private final FeedbackModeQuery feedbackModes;
    private final StoppedPractices stoppedPractices;
    private final TeamFeedbackPort feedback;
    private final TeamPlacePosts posts;
    /** The reviews that the post rests on, which the commit holds at its position 4. */
    public List<UUID> reviews(Outcome.TeamReviewed reviewed) {
        return reviewed.post().sources().stream()
                .filter(source -> source.kind() == TeamMessageSourceKind.REVIEW)
                .map(TeamPost.Source::id)
                .distinct()
                .toList();
    }

    /**
     * Whether every row that the post rests on is still read as the call read it. A frozen, ended or replaced result
     * leaves the review out of {@link SealedReviewReads#forTeam}, and a missing result counts like a frozen one. The
     * previous review must still be the one that the call read. Every
     * practice that the post rests on must still let Hephaestus show its feedback unasked: one turned to
     * {@code ON_REQUEST} or {@code OFF} during the call ends the attempt with a changed basis.
     *
     * <p>The mode check takes no lock. A mode change writes only the practice's row and reads no message, so a change
     * that commits after this check leaves the post as it leaves one written just before the change: a mode applies
     * to the feedback written after it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean basisCurrent(MentorAttempt attempt, Outcome.TeamReviewed reviewed) {
        var post = reviewed.post();
        return stillRead(
                post.workspaceId(),
                post.teamId(),
                post.reviewId(),
                post.sources().stream()
                        .collect(Collectors.groupingBy(
                                TeamPost.Source::kind, Collectors.mapping(TeamPost.Source::id, Collectors.toSet()))));
    }

    /** {@link #basisCurrent} before a call leaves, over what the call's read recorded. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean readCurrent(ReviewScope.Team team, UUID reviewId, List<BasisEdge> read) {
        return stillRead(
                team.workspaceId(),
                team.teamId(),
                reviewId,
                read.stream()
                        .collect(Collectors.groupingBy(
                                edge -> TeamMessageSourceKind.valueOf(
                                        edge.kind().name()),
                                Collectors.mapping(edge -> UUID.fromString(edge.refId()), Collectors.toSet()))));
    }

    private boolean stillRead(
            long workspace, UUID teamId, UUID reviewId, Map<TeamMessageSourceKind, Set<UUID>> sources) {
        var rows = new ArrayList<>(reads.forTeam(workspace, teamId, reviewId));
        if (rows.isEmpty()) return false;
        var earlier = new HashSet<>(sources.getOrDefault(TeamMessageSourceKind.REVIEW, Set.of()));
        earlier.remove(reviewId);
        if (!earlier.isEmpty()) {
            var previous = reads.previousForTeam(workspace, teamId, reviewId);
            if (previous.isEmpty() || !earlier.equals(Set.of(previous.get().reviewId()))) return false;
            rows.addAll(previous.get().results());
        }
        Set<Long> practices = new HashSet<>();
        var cited = sources.getOrDefault(TeamMessageSourceKind.RESULT, Set.of());
        var readable = new HashSet<UUID>();
        for (var row : rows) {
            readable.add(row.result().id());
            if (cited.contains(row.result().id()))
                practices.add(row.result().candidate().practiceId());
        }
        if (!readable.containsAll(cited)) return false;
        if (sources.containsKey(TeamMessageSourceKind.DECISION)
                || sources.containsKey(TeamMessageSourceKind.ADVICE)
                || sources.containsKey(TeamMessageSourceKind.MESSAGE)) return false;
        // A resume opens the places again, but not for a review that was asked for before the stop.
        if (stoppedPractices.ofReview(workspace, reviewId).stream().anyMatch(practices::contains)) return false;
        var places = feedbackModes.effectivePlaces(workspace, List.copyOf(practices));
        return practices.stream()
                .allMatch(practice -> places.getOrDefault(practice, FeedbackPlaces.of(FeedbackMode.OFF))
                        .allowsUnasked(FeedbackDestination.CONVERSATION));
    }

    /**
     * Records the team feedback as delivered, and the post last: the thread is the commit's last lock. The packet's
     * read already recorded the basis.
     *
     * @throws IllegalStateException when the post is not the request's, or the discussion holds other feedback
     * @throws TeamPlacePosts.SourceNotStanding when a row that the post rests on no longer stands
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome.TeamReviewed reviewed) {
        var post = reviewed.post();
        if (!post.requestId().equals(request.getId()) || !post.reviewId().equals(request.getReviewId())) {
            throw new IllegalStateException("A seal post answers its own request and review");
        }
        feedback.delivered(post.workspaceId(), Objects.requireNonNull(request.getReviewId()));
        switch (posts.post(post)) {
            case TeamPostResult.Written _, TeamPostResult.AlreadyPosted _ -> {}
            case TeamPostResult.Conflict _ ->
                throw new IllegalStateException(
                        "The discussion of review " + post.reviewId() + " holds other feedback");
            case TeamPostResult.Busy _ -> throw new IllegalStateException("A waiting post never answers busy");
        }
    }
}
