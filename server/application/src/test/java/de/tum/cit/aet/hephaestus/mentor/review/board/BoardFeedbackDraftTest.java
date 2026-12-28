package de.tum.cit.aet.hephaestus.mentor.review.board;

import static de.tum.cit.aet.hephaestus.mentor.review.board.BoardPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.mentor.board.BoardPost;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousBoardReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedBoardResult;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** The board feedback that a checked reply becomes (RV3 V24, V30, § 5.2). */
@Tag("unit")
class BoardFeedbackDraftTest {
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");
    private static final ReviewScope.Board BOARD = new ReviewScope.Board(41, 70);

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID review = UUID.randomUUID();
    private final UUID request = UUID.randomUUID();
    private final SealedBoardResult route =
            result(3, ResultOutcome.NOT_MET, "The route has no fallback", UUID.randomUUID(), SEALED);
    private final SealedBoardResult labels =
            result(4, ResultOutcome.MET, "The labels are clear", route.versionId(), SEALED);
    private final SealedBoardResult earlier =
            result(3, ResultOutcome.NOT_MET, "The route is unclear", UUID.randomUUID(), SEALED.minusSeconds(86_400));

    /** Every result and version that the call read is a source, so redacting any of them removes the feedback. */
    @Test
    void shouldRestOnEveryResultAndVersionThatTheCallRead() {
        var packet = packet();

        var post = BoardFeedbackDraft.of(
                BOARD, review, request, packet, reply(route.result().id()));

        var expected = packet.sources().stream()
                .filter(source -> source.kind() == BasisKind.RESULT || source.kind() == BasisKind.VERSION)
                .map(source -> tuple(BoardPost.Kind.valueOf(source.kind().name()), source.id()))
                .toList();
        assertThat(expected).hasSizeGreaterThan(3);
        assertThat(post.sources())
                .extracting(BoardPost.Source::kind, BoardPost.Source::id)
                .containsExactlyElementsOf(expected);
        assertThat(post.reviews()).containsExactlyInAnyOrderElementsOf(packet.idsOf(BasisKind.REVIEW));
        assertThat(post.reviews()).hasSize(2).contains(review);
        assertThat(post.workspaceId()).isEqualTo(BOARD.workspaceId());
        assertThat(post.boardId()).isEqualTo(BOARD.boardId());
        assertThat(post.requestId()).isEqualTo(request);
        assertThat(post.reviewId()).isEqualTo(review);
        assertThat(post.body()).isEqualTo("The route has no fallback.");
    }

    /** V24: the post cites what the reply cites and nothing else; the earlier review is cited only when named. */
    @Test
    void shouldCiteOnlyTheResultsThatTheReplyCites() {
        var post = BoardFeedbackDraft.of(
                BOARD,
                review,
                request,
                packet(),
                reply(route.result().id(), earlier.result().id()));

        assertThat(post.sources())
                .filteredOn(BoardPost.Source::cited)
                .extracting(BoardPost.Source::kind, BoardPost.Source::id)
                .containsExactly(
                        tuple(BoardPost.Kind.RESULT, route.result().id()),
                        tuple(BoardPost.Kind.RESULT, earlier.result().id()));
    }

    @Test
    void shouldRefuseACitationThatThePacketDidNotRead() {
        var reply = reply(UUID.randomUUID());

        assertThatThrownBy(() -> BoardFeedbackDraft.of(BOARD, review, request, packet(), reply))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static BoardFeedbackReply.Accepted reply(UUID... citations) {
        return new BoardFeedbackReply.Accepted("The route has no fallback.", List.of(citations));
    }

    private BoardFeedbackPacket packet() {
        return packet(route, labels, earlier);
    }

    private BoardFeedbackPacket packet(SealedBoardResult route, SealedBoardResult labels, SealedBoardResult earlier) {
        return BoardFeedbackPacket.of(
                mapper,
                new BoardFeedbackPacket.Input(
                        BOARD.workspaceId(),
                        BOARD.boardId(),
                        review,
                        SEALED,
                        List.of(route, labels),
                        new PreviousBoardReview(UUID.randomUUID(), earlier.recordedAt(), List.of(earlier))));
    }
}
