package de.tum.cit.aet.hephaestus.mentor.review.board;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.runtime.BasisEdge;
import de.tum.cit.aet.hephaestus.mentor.runtime.BoardAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.BoardReadHold;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorBoardAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousBoardReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedBoardResult;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The read transaction of board feedback (RV3 § 4, read; § 5.2): it holds the board and the reviews it reads, reads
 * them, assembles the packet and records as the attempt's basis what reached the call. No model call runs inside it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class BoardFeedbackRead {
    private final MentorBoardAttempts attempts;
    private final SealedReviewReads reads;
    private final FeedbackModeQuery feedbackModes;
    private final StoppedPractices stoppedPractices;
    private final ObjectMapper mapper;

    sealed interface Read {}

    /** @param review the sealed review that the call names */
    record Packet(SealedReviewRef review, BoardFeedbackPacket packet, ContextPacket.Ready ready) implements Read {
        @Override
        public String toString() {
            return "BoardFeedbackRead.Packet[review=" + review.reviewId() + "]";
        }
    }

    /** The review ends without a post, for {@code post}. */
    record Silent(ReviewOutcome post) implements Read {}

    /** The lease no longer holds the attempt. */
    record Lost() implements Read {}

    /** The board's authority over the review no longer holds. */
    record Refused(MentorRequest.EndReason reason) implements Read {}

    @Transactional
    public Read read(BoardAttemptLease lease) {
        var board = lease.board();
        long workspace = board.workspaceId();
        var review = attempts.sealedOf(lease).orElse(null);
        if (review == null) return new Lost();
        var reviewId = review.reviewId();
        // The hold locks every review that the read reads, so the earlier review is found before it, unlocked, and
        // read again under the hold.
        var reviewIds = new ArrayList<UUID>();
        reviewIds.add(reviewId);
        reads.previousForBoard(workspace, board.boardId(), reviewId)
                .ifPresent(previous -> reviewIds.add(previous.reviewId()));
        switch (attempts.holdForRead(lease, reviewIds)) {
            case BoardReadHold.Held _ -> {}
            case BoardReadHold.Lost _ -> {
                return new Lost();
            }
            case BoardReadHold.Refused refused -> {
                return new Refused(refused.reason());
            }
        }
        var sealedAt = reads.sealedAt(workspace, board.boardId(), reviewId).orElse(null);
        var results = reads.forBoard(workspace, board.boardId(), reviewId);
        if (sealedAt == null || results.isEmpty()) return new Silent(ReviewOutcome.NOTHING_TO_SAY);
        // Under the hold the earlier review can only have gone, never changed: an older one is never read in its place.
        var previous = reads.previousForBoard(workspace, board.boardId(), reviewId)
                .filter(earlier -> reviewIds.contains(earlier.reviewId()))
                .orElse(null);
        var read = new Postable(results, previous);
        var postable = postable(
                read,
                feedbackModes.effectivePlaces(workspace, read.practiceIds()),
                stoppedPractices.ofReview(workspace, reviewId));
        if (postable.results().isEmpty()) return new Silent(ReviewOutcome.NOT_ENABLED);
        var fit = BoardFeedbackPacket.fit(
                mapper,
                new BoardFeedbackPacket.Input(
                        workspace, board.boardId(), reviewId, sealedAt, postable.results(), postable.previous()));
        if (!(fit instanceof BoardFeedbackPacket.Fitted(var called, var ready))) {
            return new Silent(ReviewOutcome.TOO_LARGE);
        }
        if (!attempts.recordBasis(lease, edges(called))) return new Lost();
        return new Packet(review, called, ready);
    }

    /** What the read found, before the feedback settings choose what a post may show. */
    record Postable(
            List<SealedBoardResult> results, @Nullable PreviousBoardReview previous) {
        Postable {
            results = List.copyOf(results);
        }

        List<Long> practiceIds() {
            var ids = new ArrayList<Long>();
            results.forEach(row -> ids.add(row.result().candidate().practiceId()));
            if (previous != null)
                previous.results()
                        .forEach(row -> ids.add(row.result().candidate().practiceId()));
            return ids.stream().distinct().toList();
        }
    }

    /**
     * Only practices whose feedback Hephaestus shows on the work unasked, because everybody who opens the board reads it.
     * Feedback holds no result of another practice, current or earlier. A practice without places is off.
     *
     * @param stopped the practices that an admin stopped after the review was asked for, also when they were resumed
     */
    static Postable postable(Postable read, Map<Long, FeedbackPlaces> places, Set<Long> stopped) {
        Predicate<Long> posted = practice -> !stopped.contains(practice)
                && places.getOrDefault(practice, FeedbackPlaces.of(FeedbackMode.OFF))
                        .allowsUnasked(FeedbackDestination.ON_WORK);
        var previous = read.previous();
        @Nullable PreviousBoardReview earlier = null;
        if (previous != null) {
            var rows = previous.results().stream()
                    .filter(row -> posted.test(row.result().candidate().practiceId()))
                    .toList();
            if (!rows.isEmpty()) earlier = new PreviousBoardReview(previous.reviewId(), previous.sealedAt(), rows);
        }
        return new Postable(
                read.results().stream()
                        .filter(row -> posted.test(row.result().candidate().practiceId()))
                        .toList(),
                earlier);
    }

    private static List<BasisEdge> edges(BoardFeedbackPacket packet) {
        return packet.sources().stream()
                .map(source -> new BasisEdge(source.kind(), source.id().toString(), source.revision(), source.at()))
                .toList();
    }
}
