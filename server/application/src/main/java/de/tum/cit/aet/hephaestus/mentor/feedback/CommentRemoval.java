package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes the comments behind feedback that its developer disagrees with, when the developer asks for it with the
 * answer. It records no decision, because a decision takes back the whole feedback and names who made it.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class CommentRemoval {
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final CommentWishes wishes;
    private final FeedbackSendQueue sendQueue;
    private final FeedbackDeliveryPolicy policy;

    /**
     * Locks this feedback and each feedback with a copy that the removal is about, in id order. A mark locks its
     * feedback in the same order.
     */
    public void lock(long workspaceId, UUID feedbackId, long developerId) {
        Stream.concat(
                        Stream.of(feedbackId),
                        about(workspaceId, feedbackId, developerId).stream().map(FeedbackCopy::getFeedbackId))
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .forEach(id -> feedback.lockByIdAndWorkspaceId(id, workspaceId));
    }

    /**
     * Asks for the removal. The caller holds the locks of {@link #lock}. A second request tries a removal again that the
     * provider did not confirm, and changes nothing else.
     */
    public void ask(long workspaceId, UUID feedbackId, long developerId) {
        var asked = about(workspaceId, feedbackId, developerId).stream()
                .filter(copy -> !copy.deletedOnWork())
                .toList();
        asked.stream()
                .map(FeedbackCopy::getFeedbackId)
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .forEach(id -> ask(
                        feedback.lockByIdAndWorkspaceId(id, workspaceId).orElseThrow(),
                        asked.stream()
                                .filter(copy -> copy.getFeedbackId().equals(id))
                                .map(FeedbackCopy::getId)
                                .toList()));
    }

    private void ask(Feedback row, Collection<UUID> asked) {
        long workspaceId = row.getWorkspaceId();
        UUID id = row.getId();
        boolean first = wishes.askRemoval(row, asked) > 0;
        var children = copies.lockByFeedbackId(workspaceId, id);
        if (!first
                && children.stream()
                        .noneMatch(copy -> asked.contains(copy.getId())
                                && (copy.removalRetryable()
                                        || copy.needsRemoval()
                                        || copy.getState() == FeedbackCopyState.WRITE_STARTED))) return;
        // A send that runs or waits sees the request when it ends (FeedbackSendTransactions#ended).
        boolean idle = sendQueue
                .current(workspaceId, id)
                .filter(send -> send.getState() != FeedbackSendState.DONE)
                .isEmpty();
        // Its end gives only a copy without an error another try.
        if (!idle) copies.askCorrectionAgain(workspaceId, id, asked);
        if (has(children, asked, Set.of(FeedbackCopyState.WRITE_STARTED))) {
            // Only a read of the provider finds a comment whose write lost its answer. The removal of each copy follows
            // it, because a removal waits for that proof.
            if (idle) sendQueue.queue(row, FeedbackSendAction.POST, FeedbackSendState.PENDING);
        } else if (has(children, asked, Set.of(FeedbackCopyState.POSTED, FeedbackCopyState.RETRACTED))
                || children.stream().anyMatch(FeedbackCopy::needsRemoval)) {
            if (idle) sendQueue.queue(row, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        } else if (row.getState() != FeedbackState.WITHHELD
                && children.stream().allMatch(copy -> copy.getState() == FeedbackCopyState.WITHHELD)) {
            policy.withhold(row, FeedbackStopReason.REACTED_DISAGREE);
        }
    }

    /**
     * What the person's removal left on the work. {@code null} without one, when nothing reached the work, or when
     * another comment of the same feedback stays there.
     */
    static @Nullable FeedbackCardCopyState state(List<FeedbackCopy> own) {
        var asked = own.stream()
                .filter(copy ->
                        copy.getRemovalAskedAt() != null && FeedbackCardFacts.REACHED_WORK.contains(copy.getState()))
                .toList();
        if (asked.isEmpty()) return null;
        if (asked.stream()
                .anyMatch(copy -> !copy.deletedOnWork()
                        && (copy.getState() != FeedbackCopyState.RETRACTED || copy.restoreUnconfirmed())))
            return FeedbackCardCopyState.REMOVAL_ASKED;
        return own.stream()
                        .anyMatch(copy -> copy.getRemovalAskedAt() == null
                                && !copy.deletedOnWork()
                                && copy.getState() == FeedbackCopyState.POSTED)
                ? null
                : FeedbackCardCopyState.REMOVED;
    }

    private static boolean has(List<FeedbackCopy> children, Collection<UUID> asked, Set<FeedbackCopyState> states) {
        return children.stream().anyMatch(copy -> asked.contains(copy.getId()) && states.contains(copy.getState()));
    }

    private List<FeedbackCopy> about(long workspaceId, UUID feedbackId, long developerId) {
        var asked = feedback.findByIdAndWorkspaceId(feedbackId, workspaceId).orElseThrow();
        // A practice-page feedback names no item: its review does.
        var items = asked.getItemId() != null
                ? List.of(asked.getItemId())
                : feedback.findReviewItems(workspaceId, List.of(asked.getReviewId())).stream()
                        .map(FeedbackRepository.ReviewItem::getItemId)
                        .toList();
        if (items.isEmpty()) return List.of();
        var ids = copies.copyIdsAbout(workspaceId, developerId, List.of(feedbackId), items);
        return ids.isEmpty() ? List.of() : copies.findByWorkspaceIdAndIdIn(workspaceId, ids);
    }
}
