package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The comments that rest on a result marked as incorrect, as staff may know them. A developer can ask to remove the same
 * comment, which staff must not learn. That request changes the error, the stop reason and the readback of a copy, so
 * nothing here depends on them: only the mark and whether the comment was taken off the work decide.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MarkedComments {
    private final FeedbackCopyRepository copies;

    /**
     * The copies of a feedback in their order, which of them rest on a marked result, and where the comments of those
     * stand: {@code null} when none of them reached the work.
     */
    record Read(
            List<FeedbackCopy> copies,
            Set<UUID> marked,
            @Nullable MarkedCommentState state) {}

    public Read read(Feedback row) {
        var own = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(row.getWorkspaceId(), row.getId());
        var marked = of(row);
        return new Read(own, marked, state(row, own, marked));
    }

    private @Nullable MarkedCommentState state(Feedback row, Collection<FeedbackCopy> own, Set<UUID> marked) {
        if (row.getDestination() != FeedbackDestination.ON_WORK) return null;
        if (!onWork(row, own, marked).isEmpty()) return MarkedCommentState.ON_WORK;
        return own.stream()
                        .anyMatch(
                                copy -> marked.contains(copy.getId()) && copy.getState() == FeedbackCopyState.RETRACTED)
                ? MarkedCommentState.TAKEN_BACK
                : null;
    }

    /** The marked copies whose comment can still be on the work with the words of this feedback. */
    public Set<UUID> onWork(Feedback row, Collection<FeedbackCopy> own, Set<UUID> marked) {
        return own.stream()
                .filter(copy -> marked.contains(copy.getId()) && canBeOnWork(row, copy))
                .map(FeedbackCopy::getId)
                .collect(Collectors.toUnmodifiableSet());
    }

    private boolean canBeOnWork(Feedback row, FeedbackCopy copy) {
        String comment = copy.getExternalRef();
        if (comment == null || copy.deletedOnWork()) return false;
        // A request to remove a retracted copy leaves the same readback as a restore without an answer.
        if (copy.getState() == FeedbackCopyState.RETRACTED)
            return copy.getRemovalAskedAt() == null && copy.restoreUnconfirmed();
        return copy.getState() == FeedbackCopyState.POSTED
                && !copies.hasNewerSummaryReceipt(row.getWorkspaceId(), row.getId(), comment);
    }

    /** The copies of this feedback that rest on a marked result. */
    public Set<UUID> of(Feedback row) {
        return copies.incorrectCopyIdsOf(row.getWorkspaceId(), List.of(row.getId()));
    }
}
