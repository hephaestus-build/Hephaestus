package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfResults;
import de.tum.cit.aet.hephaestus.reviews.review.TeamContent;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class FeedbackOfResultsAdapter implements FeedbackOfResults {
    private final FeedbackRepository feedback;
    private final FeedbackBasisRead basis;
    private final FeedbackCopyRepository copies;
    private final FeedbackVisibilityService visibility;

    @Override
    public List<Piece> forStaff(long workspaceId, TeamContent content, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return List.of();
        var rows = feedback.findReadableByResults(
                workspaceId, resultIds, content.teamsParameter(), content.endedReviewsParameter());
        if (rows.isEmpty()) return List.of();
        var ids = rows.stream().map(Feedback::getId).toList();
        var basisOf = basis.readAll(workspaceId, ids, content);
        var onWork = rows.stream()
                .filter(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                .map(Feedback::getId)
                .toList();
        var copiesOf = onWork.isEmpty()
                ? Collections.<UUID, List<FeedbackCopy>>emptyMap()
                : copies.findByWorkspaceIdAndFeedbackIdInOrderByPositionAsc(workspaceId, onWork).stream()
                        .collect(Collectors.groupingBy(FeedbackCopy::getFeedbackId));
        var withdrawn = visibility.withdrawnAt(workspaceId, onWork).keySet();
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
                            ? onWork(
                                    row,
                                    readable,
                                    snapshot.readable(),
                                    copiesOf.getOrDefault(id, List.of()),
                                    withdrawn.contains(id))
                            : new OnPracticePage(id, readable));
        }
        return List.copyOf(pieces);
    }

    private static OnWork onWork(
            Feedback row, List<UUID> resultIds, boolean readable, List<FeedbackCopy> copies, boolean withdrawn) {
        boolean folded = StaffStopReasons.folded(row.getStopReason());
        var shown = copies.stream()
                .filter(copy ->
                        !StaffStopReasons.hidesCopy(row.getDestination(), row.getStopReason(), copy.getStopReason()))
                .toList();
        boolean words = row.getBody() != null || shown.stream().anyMatch(copy -> copy.getBody() != null);
        return new OnWork(
                row.getId(),
                resultIds,
                row.getState(),
                row.getDeliveredAt(),
                readable && !folded ? row.getBody() : null,
                !readable && !folded && words,
                shown.stream()
                        .filter(copy -> copy.getKind() != FeedbackCopyKind.CHAT_TURN)
                        .map(copy -> copy(copy, withdrawn))
                        .toList());
    }

    private static Copy copy(FeedbackCopy copy, boolean withdrawn) {
        var state = state(copy, withdrawn);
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

    private static CopyState state(FeedbackCopy copy, boolean withdrawn) {
        return switch (copy.getState()) {
            case PLANNED -> CopyState.WAITING;
            case WRITE_STARTED -> CopyState.UNKNOWN;
            case POSTED -> withdrawn ? CopyState.REMOVED : CopyState.POSTED;
            // A write that started can have reached the work, until a read proves that it did not.
            case FAILED, WITHHELD ->
                copy.getWriteStartedAt() != null && copy.getReadback() != FeedbackCopyReadback.ABSENT
                        ? CopyState.UNKNOWN
                        : CopyState.NOT_POSTED;
            case RETRACTED -> copy.restoreUnconfirmed() ? CopyState.UNKNOWN : CopyState.REMOVED;
        };
    }
}
