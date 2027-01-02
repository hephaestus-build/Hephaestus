package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardSectionReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.Boards;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.BoardReviewOutputRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.BoardFeedbackReads;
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
    /** A board review has at most one check for each chosen practice. */
    private static final int MAX_CHECKS = 100;

    private static final int MAX_REVIEWS = 20;

    private final ReviewRepository reviews;
    private final BoardReviewAvailability availability;
    private final BoardCaptures captures;
    private final Boards boards;
    private final BoardSectionReader sections;
    private final ItemIndexService items;
    private final BoardReviewOutputRepository output;
    private final ReviewCheckQueryService presentation;
    private final BoardFeedbackReads feedback;
    private final ItemOrigins.References references;

    /**
     * @param open whether something can still come: the review runs, or Hephaestus still writes
     * @param feedback null while there is none
     */
    public record BoardReview(
            UUID reviewId,
            ReviewStatus status,
            Instant createdAt,
            boolean open,
            BoardFeedbackReads.@Nullable Written feedback,
            ProviderReference reference) {}

    /** @param checks newest first */
    public record Detail(BoardReview review, List<BoardCheck> checks) {}

    /** @param citations the elements of the board that the check rests on, in citation order */
    public record BoardCheck(ReviewCheckDTO check, List<Citation> citations) {}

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
        var checks = checks(workspaceId, review);
        // Asked after the rows: a version that ended during this read shows nothing, never a part.
        return present(workspaceId, board, List.of(review)).stream()
                .findFirst()
                .map(shown -> new Detail(shown, checks));
    }

    @Transactional(readOnly = true)
    public EvidencePiece evidence(
            PersonAct act, long workspaceId, UUID boardKey, UUID reviewId, UUID checkId, int index) {
        var board = board(act, workspaceId, boardKey).orElse(null);
        if (board == null || index < 0) return EvidencePiece.UNAVAILABLE;
        var review = reviews.findOfBoard(workspaceId, board.itemId(), reviewId).orElse(null);
        if (review == null || review.getItemVersion() == null) return EvidencePiece.UNAVAILABLE;
        var check = output.findByWorkspaceIdAndReviewIdAndId(workspaceId, reviewId, checkId)
                .orElse(null);
        if (check == null
                || check.getItemId() != board.itemId()
                || !review.getItemVersion().equals(check.getRevision())
                || !presentation.readableOnBoard(workspaceId, Set.of(checkId)).contains(checkId))
            return EvidencePiece.UNAVAILABLE;
        var elements = presentation.citedElements(workspaceId, List.of(check)).getOrDefault(checkId, List.of());
        if (index >= elements.size()) return EvidencePiece.UNAVAILABLE;
        UUID version;
        try {
            version = UUID.fromString(review.getItemVersion());
        } catch (IllegalArgumentException invalid) {
            return EvidencePiece.UNAVAILABLE;
        }
        var piece = sections.section(workspaceId, board.id(), version, elements.get(index));
        return availability.unavailable(workspaceId, List.of(review)).isEmpty() ? piece : EvidencePiece.UNAVAILABLE;
    }

    private Optional<Board> board(PersonAct act, long workspaceId, UUID boardKey) {
        return captures.boardWithKey(act, workspaceId, boardKey)
                .flatMap(boardId -> items.findSubmission(workspaceId, ItemKind.CAPTURED_BOARD, boardId)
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
        var reference = BoardSectionReader.reference(references, board.id());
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

    private List<BoardCheck> checks(long workspaceId, Review review) {
        var version = review.getItemVersion();
        if (version == null) return List.of();
        var found = output.findNewest(workspaceId, review.getId(), MAX_CHECKS);
        var loaded = found.stream().collect(Collectors.toMap(ReviewCheck::getId, Function.identity()));
        var shown = presentation.boardChecks(workspaceId, found);
        var elements = presentation.citedElements(
                workspaceId,
                shown.stream()
                        .filter(check -> !check.withheld())
                        .flatMap(check -> Optional.ofNullable(loaded.get(check.id())).stream())
                        .toList());
        var cited = new HashSet<String>();
        elements.values().forEach(cited::addAll);
        Map<String, String> labels = boards.labels(workspaceId, UUID.fromString(version), cited);
        return shown.stream()
                .map(check -> new BoardCheck(
                        check,
                        elements.getOrDefault(check.id(), List.of()).stream()
                                .map(element -> new Citation(element, labels.get(element)))
                                .toList()))
                .toList();
    }
}
