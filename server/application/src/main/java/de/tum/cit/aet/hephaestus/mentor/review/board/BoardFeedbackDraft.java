package de.tum.cit.aet.hephaestus.mentor.review.board;

import de.tum.cit.aet.hephaestus.mentor.board.BoardPost;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;

/**
 * The feedback that a checked reply becomes (RV3 § 5.2). It rests on every row that the call read, cited or not, so it
 * goes when one of them goes. It cites only the results that the reply cites.
 */
public final class BoardFeedbackDraft {
    private BoardFeedbackDraft() {}

    /**
     * @param requestId the mentor request that the post answers
     * @throws IllegalArgumentException when the reply cites a result that the packet did not read
     */
    public static BoardPost of(
            ReviewScope.Board board,
            UUID reviewId,
            UUID requestId,
            BoardFeedbackPacket packet,
            BoardFeedbackReply.Accepted reply) {
        var cited = reply.citations();
        if (!packet.citable().containsAll(cited)) {
            throw new IllegalArgumentException("A post cites only results that its packet read");
        }
        var sources = new ArrayList<BoardPost.Source>();
        for (var source : packet.sources()) {
            switch (source.kind()) {
                case RESULT ->
                    sources.add(new BoardPost.Source(BoardPost.Kind.RESULT, source.id(), cited.contains(source.id())));
                case VERSION -> sources.add(new BoardPost.Source(BoardPost.Kind.VERSION, source.id(), false));
                // A problem goes with its result, and a review stays when its results go.
                case PROBLEM, REVIEW -> {}
                default -> throw new IllegalArgumentException("A board call reads no " + source.kind());
            }
        }
        return new BoardPost(
                board.workspaceId(),
                board.boardId(),
                reviewId,
                requestId,
                reply.body(),
                Set.copyOf(packet.idsOf(BasisKind.REVIEW)),
                sources);
    }
}
