package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfResults;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class FeedbackOfResultsAdapter implements FeedbackOfResults {
    private final FeedbackRepository feedback;
    private final FeedbackBasisRead basis;
    private final FeedbackCopyRepository copies;
    private final ReviewFeedbackRead decisions;

    @Override
    public String stopReasonForStaff(String stored) {
        return StaffStopReasons.NOT_SENT_AGAIN.stream()
                        .anyMatch(reason -> reason.name().equals(stored))
                ? FeedbackStopReason.NOT_SENT_AGAIN.name()
                : stored;
    }

    @Override
    public Map<UUID, FeedbackAfterReviewDTO> afterReviews(long workspaceId, Collection<UUID> reviewIds, boolean own) {
        return decisions.read(workspaceId, reviewIds, own);
    }

    @Override
    public List<Piece> forStaff(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return List.of();
        var based = feedback.idsBasedOn(workspaceId, resultIds.toArray(UUID[]::new));
        if (based.isEmpty()) return List.of();
        var shared = feedback.findReadableIds(workspaceId, based);
        if (shared.isEmpty()) return List.of();
        var rows = feedback.findByWorkspaceIdAndIdIn(workspaceId, shared).stream()
                .sorted(Comparator.comparing(Feedback::getCreatedAt).thenComparing(Feedback::getId))
                .toList();
        var ids = rows.stream().map(Feedback::getId).toList();
        var basisOf = basis.readAll(workspaceId, ids);
        var onWork = rows.stream()
                .filter(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                .map(Feedback::getId)
                .toList();
        var copiesOf = onWork.isEmpty()
                ? Collections.<UUID, List<FeedbackCopy>>emptyMap()
                : copies.findByWorkspaceIdAndFeedbackIdInOrderByPositionAsc(workspaceId, onWork).stream()
                        .collect(Collectors.groupingBy(FeedbackCopy::getFeedbackId));
        var asked = Set.copyOf(resultIds);
        var pieces = new ArrayList<Piece>();
        for (var row : rows) {
            var id = row.getId();
            var snapshot = Objects.requireNonNull(basisOf.get(id));
            var readable = snapshot.edges().stream()
                    .map(FeedbackBasisRepository.ReadRow::resultId)
                    .distinct()
                    .toList();
            // Staff may not read the result that led here, so they do not learn of the feedback through it.
            if (Collections.disjoint(readable, asked)) continue;
            pieces.add(
                    row.getDestination() == FeedbackDestination.ON_WORK
                            ? onWork(row, readable, snapshot.readable(), copiesOf.getOrDefault(id, List.of()))
                            : new OnPracticePage(
                                    id,
                                    readable.stream().filter(asked::contains).toList()));
        }
        return List.copyOf(pieces);
    }

    private static OnWork onWork(Feedback row, List<UUID> resultIds, boolean readable, List<FeedbackCopy> copies) {
        boolean folded = StaffStopReasons.folded(row.getStopReason());
        var shown = copies.stream()
                .filter(copy -> copy.getKind() != FeedbackCopyKind.CHAT_TURN)
                .filter(copy ->
                        !StaffStopReasons.hidesCopy(row.getDestination(), row.getStopReason(), copy.getStopReason()))
                .toList();
        boolean words = row.getBody() != null || shown.stream().anyMatch(copy -> copy.getBody() != null);
        return new OnWork(
                row.getId(),
                resultIds,
                state(row.getState()),
                row.getDeliveredAt(),
                readable && !folded ? row.getBody() : null,
                !readable && !folded && words,
                shown.stream().map(FeedbackOfResultsAdapter::copy).toList());
    }

    private static Copy copy(FeedbackCopy copy) {
        var state = state(copy);
        return new Copy(
                switch (copy.getKind()) {
                    case SUMMARY -> Kind.SUMMARY;
                    case LINE_NOTE -> Kind.LINE_NOTE;
                    case FILE_NOTE -> Kind.FILE_NOTE;
                    case CHAT_TURN -> throw new IllegalStateException("A chat turn is not a comment on the work");
                },
                state,
                copy.getPostedAt(),
                state == CopyState.POSTED ? copy.getExternalUrl() : null);
    }

    private static State state(FeedbackState state) {
        return switch (state) {
            case AWAITING_APPROVAL -> State.AWAITING_APPROVAL;
            case READY -> State.READY;
            case DELIVERED -> State.DELIVERED;
            case UNCONFIRMED -> State.UNCONFIRMED;
            case WITHHELD -> State.WITHHELD;
            case REJECTED -> State.REJECTED;
            case REPLACED -> State.REPLACED;
            case FAILED -> State.FAILED;
        };
    }

    private static CopyState state(FeedbackCopy copy) {
        return switch (copy.getState()) {
            case PLANNED -> CopyState.WAITING;
            case WRITE_STARTED -> CopyState.UNKNOWN;
            // Withdrawing is decided first. The comment is on the work until its removal is confirmed.
            case POSTED -> copy.deletedOnWork() ? CopyState.REMOVED : CopyState.POSTED;
            // A write that started can have reached the work, also when a later read did not find its comment.
            // An edit is different: a read that finds no comment proves that the edit changed nothing.
            case FAILED, WITHHELD ->
                copy.getWriteStartedAt() != null
                                && (copy.getReadback() != FeedbackCopyReadback.ABSENT || copy.getEditedRef() == null)
                        ? CopyState.UNKNOWN
                        : CopyState.NOT_POSTED;
            case RETRACTED -> copy.restoreUnconfirmed() ? CopyState.UNKNOWN : CopyState.REMOVED;
        };
    }
}
