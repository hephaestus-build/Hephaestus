package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the commit of board feedback checks and writes, in the commit's transaction after its CAS (RV3 § 4, the board
 * commit). The REVIEW kind's rules call it for a {@link Outcome.BoardReviewed}.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class BoardFeedbackCommit {
    private final SealedReviewReads reads;
    private final FeedbackModeQuery feedbackModes;
    private final StoppedPractices stoppedPractices;
    private final BoardFeedbackPort feedback;
    private final BoardFeedbackStore store;

    /**
     * Whether every row that the post rests on is still read as the call read it. A frozen, ended or replaced result
     * leaves the review out of {@link SealedReviewReads#forBoard}, and a missing result counts like a frozen one. The
     * previous review must still be the one that the call read. Every
     * practice that the post rests on must still let Hephaestus show its feedback unasked: one turned to
     * {@code ON_REQUEST} or {@code OFF} during the call ends the attempt with a changed basis.
     *
     * <p>The mode check takes no lock. A mode change writes only the practice's row and reads no message, so a change
     * that commits after this check leaves the post as it leaves one written just before the change: a mode applies
     * to the feedback written after it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean basisCurrent(MentorAttempt attempt, Outcome.BoardReviewed reviewed) {
        var post = reviewed.post();
        return stillRead(
                post.workspaceId(), post.boardId(), post.reviewId(), post.reviews(), Set.copyOf(post.results()));
    }

    /** {@link #basisCurrent} before a call leaves, over what the call's read recorded. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean readCurrent(ReviewScope.Board board, UUID reviewId, List<BasisEdge> read) {
        return stillRead(
                board.workspaceId(),
                board.boardId(),
                reviewId,
                ids(read, BasisKind.REVIEW),
                ids(read, BasisKind.RESULT));
    }

    private static Set<UUID> ids(List<BasisEdge> read, BasisKind kind) {
        return read.stream()
                .filter(edge -> edge.kind() == kind)
                .map(edge -> UUID.fromString(edge.refId()))
                .collect(Collectors.toSet());
    }

    private boolean stillRead(long workspace, long boardId, UUID reviewId, Set<UUID> reviews, Set<UUID> rested) {
        var rows = new ArrayList<>(reads.forBoard(workspace, boardId, reviewId));
        if (rows.isEmpty()) return false;
        var earlier = new HashSet<>(reviews);
        earlier.remove(reviewId);
        if (!earlier.isEmpty()) {
            var previous = reads.previousForBoard(workspace, boardId, reviewId);
            if (previous.isEmpty() || !earlier.equals(Set.of(previous.get().reviewId()))) return false;
            rows.addAll(previous.get().results());
        }
        Set<Long> practices = new HashSet<>();
        var readable = new HashSet<UUID>();
        for (var row : rows) {
            readable.add(row.result().id());
            if (rested.contains(row.result().id()))
                practices.add(row.result().candidate().practiceId());
        }
        if (!readable.containsAll(rested)) return false;
        return allows(workspace, reviewId, practices);
    }

    boolean allows(long workspace, UUID reviewId, Set<Long> practices) {
        // A resume opens the places again, but not for a review that was asked for before the stop.
        if (stoppedPractices.ofReview(workspace, reviewId).stream().anyMatch(practices::contains)) return false;
        var places = feedbackModes.effectivePlaces(workspace, List.copyOf(practices));
        return practices.stream()
                .allMatch(practice -> places.getOrDefault(practice, FeedbackPlaces.of(FeedbackMode.OFF))
                        .allowsUnasked(FeedbackDestination.ON_WORK));
    }

    /**
     * Records the board feedback as delivered, and the post last. The packet's read already recorded the basis.
     *
     * @throws IllegalStateException when the post is not the request's
     * @throws BoardFeedbackStore.SourceGone when a row that the post rests on is gone
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome.BoardReviewed reviewed) {
        var post = reviewed.post();
        if (!post.requestId().equals(request.getId()) || !post.reviewId().equals(request.getReviewId())) {
            throw new IllegalStateException("Board feedback answers its own request and review");
        }
        feedback.delivered(post.workspaceId(), Objects.requireNonNull(request.getReviewId()));
        store.write(post);
    }
}
