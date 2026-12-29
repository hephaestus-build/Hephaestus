package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackReads;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.work.spi.BoardSectionReader;
import de.tum.cit.aet.hephaestus.work.spi.Boards;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The reviews of a board as a member who opened it reads them (ADR 0165). The board's key proves that they opened it,
 * whoever asked for the review. A review whose board is no longer stored is absent, as an unknown one is.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardReviewReads {
    /** A board review has at most one result for each chosen practice. */
    private static final int MAX_RESULTS = 100;

    private static final int MAX_REVIEWS = 20;

    private final ReviewRepository reviews;
    private final BoardReviewAvailability availability;
    private final BoardCaptures captures;
    private final Boards boards;
    private final BoardSectionReader sections;
    private final ItemIndexService items;
    private final BoardReviewOutputRepository output;
    private final ReviewResultQueryService presentation;
    private final BoardFeedbackReads feedback;
    private final WorkReferences references;

    /**
     * @param open whether something can still come: the review runs, or the Mentor still writes
     * @param feedback null while there is none
     */
    public record BoardReview(
            UUID reviewId,
            ReviewStatus status,
            Instant createdAt,
            boolean open,
            BoardFeedbackReads.@Nullable Written feedback,
            ProviderReference reference) {}

    /** @param results newest first */
    public record Detail(BoardReview review, List<BoardResult> results) {}

    /** @param citations the elements of the board that the result rests on, in citation order */
    public record BoardResult(ReviewResultDTO result, List<Citation> citations) {}

    /** @param label what the reviewed version calls the element; null when it holds no such element */
    public record Citation(String elementId, @Nullable String label) {}

    private record Board(long id, long itemId) {}

    /** The newest reviews of the board, the newest first. Empty for an unknown key, as for a board without a review. */
    @Transactional(readOnly = true)
    public List<BoardReview> list(PersonAct act, long workspaceId, UUID boardKey) {
        return board(act, workspaceId, boardKey)
                .map(board -> present(
                        workspaceId, board, reviews.findNewestOfBoard(workspaceId, board.itemId(), MAX_REVIEWS)))
                .orElse(List.of());
    }

    /** Empty for a review of another board, as for an unknown one. */
    @Transactional(readOnly = true)
    public Optional<Detail> read(PersonAct act, long workspaceId, UUID boardKey, UUID reviewId) {
        var board = board(act, workspaceId, boardKey).orElse(null);
        if (board == null) return Optional.empty();
        var review = reviews.findOfBoard(workspaceId, board.itemId(), reviewId).orElse(null);
        if (review == null) return Optional.empty();
        var results = results(workspaceId, review);
        // Asked after the rows: a version that ended during this read shows nothing, never a part.
        return present(workspaceId, board, List.of(review)).stream()
                .findFirst()
                .map(shown -> new Detail(shown, results));
    }

    @Transactional(readOnly = true)
    public EvidencePieceDTO evidence(
            PersonAct act, long workspaceId, UUID boardKey, UUID reviewId, UUID resultId, int index) {
        var board = board(act, workspaceId, boardKey).orElse(null);
        if (board == null || index < 0) return EvidencePieceDTO.UNAVAILABLE;
        var review = reviews.findOfBoard(workspaceId, board.itemId(), reviewId).orElse(null);
        if (review == null || review.getItemVersion() == null) return EvidencePieceDTO.UNAVAILABLE;
        var result = output.findByWorkspaceIdAndReviewIdAndId(workspaceId, reviewId, resultId)
                .orElse(null);
        if (result == null
                || result.getItemId() != board.itemId()
                || !review.getItemVersion().equals(result.getItemVersion())
                || !presentation.readableOnBoard(workspaceId, Set.of(resultId)).contains(resultId))
            return EvidencePieceDTO.UNAVAILABLE;
        var elements = presentation.citedElements(workspaceId, List.of(result)).getOrDefault(resultId, List.of());
        if (index >= elements.size()) return EvidencePieceDTO.UNAVAILABLE;
        UUID version;
        try {
            version = UUID.fromString(review.getItemVersion());
        } catch (IllegalArgumentException invalid) {
            return EvidencePieceDTO.UNAVAILABLE;
        }
        var piece = sections.section(workspaceId, board.id(), version, elements.get(index));
        return availability.unavailable(workspaceId, List.of(review)).isEmpty() ? piece : EvidencePieceDTO.UNAVAILABLE;
    }

    private Optional<Board> board(PersonAct act, long workspaceId, UUID boardKey) {
        return captures.boardWithKey(act, workspaceId, boardKey)
                .flatMap(boardId -> items.findSource(workspaceId, ItemKind.CAPTURED_BOARD, boardId)
                        .map(item -> new Board(boardId, item.itemId())));
    }

    private List<BoardReview> present(long workspaceId, Board board, List<Review> found) {
        if (found.isEmpty()) return List.of();
        var written = feedback.ofReviews(
                workspaceId, board.id(), found.stream().map(Review::getId).toList());
        var texts = written.values().stream()
                .map(BoardFeedbackReads.OfReview::written)
                .filter(Objects::nonNull)
                .toList();
        var readable = presentation.readableOnBoard(
                workspaceId,
                texts.stream().flatMap(text -> text.restsOn().stream()).collect(Collectors.toSet()));
        var gone = availability.unavailable(workspaceId, found);
        var reference = references.submission(new ItemKind(ItemKind.CAPTURED_BOARD), board.id());
        return found.stream()
                .filter(review -> !gone.contains(review.getId()))
                .map(review -> {
                    var of = written.get(review.getId());
                    var text = of == null ? null : of.written();
                    return new BoardReview(
                            review.getId(),
                            review.getStatus(),
                            review.getCreatedAt(),
                            !review.getStatus().isTerminal() || (of != null && of.due()),
                            text != null && readable.containsAll(text.restsOn()) ? text : null,
                            reference);
                })
                .toList();
    }

    private List<BoardResult> results(long workspaceId, Review review) {
        var version = review.getItemVersion();
        if (version == null) return List.of();
        var found = output.findNewest(workspaceId, review.getId(), MAX_RESULTS);
        var loaded = found.stream().collect(Collectors.toMap(Result::getId, Function.identity()));
        var shown = presentation.boardResults(workspaceId, found);
        var elements = presentation.citedElements(
                workspaceId,
                shown.stream()
                        .filter(result -> !result.withheld())
                        .flatMap(result -> Optional.ofNullable(loaded.get(result.id())).stream())
                        .toList());
        var cited = new HashSet<String>();
        elements.values().forEach(cited::addAll);
        Map<String, String> labels = boards.labels(workspaceId, UUID.fromString(version), cited);
        return shown.stream()
                .map(result -> new BoardResult(
                        result,
                        elements.getOrDefault(result.id(), List.of()).stream()
                                .map(element -> new Citation(element, labels.get(element)))
                                .toList()))
                .toList();
    }
}
