package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardSectionReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.Boards;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardFindingsRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardFindingsRepository.Answered;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NotReadLine;
import de.tum.cit.aet.hephaestus.reviews.requests.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.BoardFeedbackReads;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
    /** A question can have an answer for each part of a board. More than these help nobody in an editor. */
    private static final int MAX_CHECKS = 100;

    private static final int MAX_REVIEWS = 20;

    private final ReviewRepository reviews;
    private final BoardReviewAvailability availability;
    private final BoardCaptures captures;
    private final Boards boards;
    private final BoardSectionReader sections;
    private final ItemIndexService items;
    private final BoardFindingsRepository said;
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

    /**
     * @param checks in the order of the questions
     * @param notRead what the reviewed version left out of the board, or null if it left out nothing
     */
    public record Detail(
            BoardReview review,
            List<BoardCheck> checks,
            List<BoardFinding> findings,
            @Nullable String notRead) {}

    /** @param citations the elements of the board that the answer rests on, in citation order */
    public record BoardCheck(Answered answer, List<Citation> citations) {}

    /** @param checkIds the answers of the review that the Finding explains */
    public record BoardFinding(BoardFindings.Found found, List<UUID> checkIds, List<Citation> citations) {}

    private record Said(
            List<BoardCheck> checks,
            List<BoardFinding> findings,
            @Nullable String notRead) {}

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
        var found = said(workspaceId, board, review);
        // Asked after the rows: a version that ended during this read shows nothing, never a part.
        return present(workspaceId, board, List.of(review)).stream()
                .findFirst()
                .map(shown -> new Detail(shown, found.checks(), found.findings(), found.notRead()));
    }

    /** The section of the board around the element that the answer cites at {@code index}. */
    @Transactional(readOnly = true)
    public EvidencePiece evidence(
            PersonAct act, long workspaceId, UUID boardKey, UUID reviewId, UUID checkId, int index) {
        var board = board(act, workspaceId, boardKey).orElse(null);
        if (board == null || index < 0) return EvidencePiece.UNAVAILABLE;
        var review = reviews.findOfBoard(workspaceId, board.itemId(), reviewId).orElse(null);
        var version = review == null ? null : SubmittedVersions.Ref.of(board.id(), review.getItemVersion());
        if (review == null
                || version == null
                || said.answers(workspaceId, reviewId).stream()
                        .noneMatch(answer -> answer.checkId().equals(checkId))) return EvidencePiece.UNAVAILABLE;
        var elements =
                said.elements(workspaceId, board.itemId(), List.of(checkId)).getOrDefault(checkId, List.of());
        if (index >= elements.size()) return EvidencePiece.UNAVAILABLE;
        var piece = sections.section(workspaceId, board.id(), version.versionId(), elements.get(index));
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
        var standing = said.standing(
                workspaceId,
                board.itemId(),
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
                            text != null && standing.containsAll(text.restsOn()) ? text : null,
                            reference);
                })
                .toList();
    }

    private Said said(long workspaceId, Board board, Review review) {
        var version = SubmittedVersions.Ref.of(board.id(), review.getItemVersion());
        if (version == null) return new Said(List.of(), List.of(), null);
        var answers = said.answers(workspaceId, review.getId()).stream()
                .limit(MAX_CHECKS)
                .toList();
        var findings = said.ofReview(workspaceId, board.itemId(), review.getId());
        var versions = findings.stream().map(BoardFindings.Found::versionId).toList();
        var elements = said.elements(
                workspaceId,
                board.itemId(),
                Stream.concat(answers.stream().map(Answered::checkId), versions.stream())
                        .toList());
        var explained = said.explained(workspaceId, versions);
        Map<String, String> labels = boards.labels(
                workspaceId,
                version.versionId(),
                elements.values().stream().flatMap(List::stream).collect(Collectors.toSet()));
        Function<UUID, List<Citation>> citations = id -> elements.getOrDefault(id, List.of()).stream()
                .map(element -> new Citation(element, labels.get(element)))
                .toList();
        return new Said(
                answers.stream()
                        .map(answer -> new BoardCheck(answer, citations.apply(answer.checkId())))
                        .toList(),
                findings.stream()
                        .map(finding -> new BoardFinding(
                                finding,
                                explained.getOrDefault(finding.versionId(), List.of()),
                                citations.apply(finding.versionId())))
                        .toList(),
                // Without an answer there is nothing whose limits a reader must know.
                answers.isEmpty() ? null : NotReadLine.from(boards.leftOut(workspaceId, version.versionId())));
    }
}
