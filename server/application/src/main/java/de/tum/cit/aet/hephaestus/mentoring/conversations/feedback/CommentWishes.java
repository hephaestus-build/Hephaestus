package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.CommentPlacements;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Decides which comments may be taken back under the lock of their feedback. */
@Service
@ConditionalOnServerRole
@Transactional
@RequiredArgsConstructor
class CommentWishes {
    private final FeedbackCopyRepository copies;
    private final FeedbackCopyRows rows;
    private final CommentPlacements.Corrections corrections;
    private final FeedbackBasisRepository basis;
    private final Evidence evidence;

    public void selectCorrections(Feedback row, boolean withdrawn) {
        long ws = row.getWorkspaceId();
        var children = copies.lockByFeedbackId(ws, row.getId());
        var removed = copies.copyIdsToRemove(ws, row.getId());
        var ids = children.stream()
                .filter(copy -> withdrawn || removed.contains(copy.getId()))
                .filter(copy -> mayTakeBack(row, copy, withdrawn || copy.getRemovalAskedAt() != null))
                .map(FeedbackCopy::getId)
                .toList();
        corrections.wish(ws, row.getId(), ids);
    }

    public int askRemoval(Feedback row, Collection<UUID> asked) {
        long ws = row.getWorkspaceId();
        var fresh = copies.lockByFeedbackId(ws, row.getId()).stream()
                .filter(copy -> asked.contains(copy.getId()) && copy.getRemovalAskedAt() == null)
                .toList();
        if (fresh.isEmpty()) return 0;
        var ids = fresh.stream().map(FeedbackCopy::getId).toList();
        // The request still prevents a future write of a copy whose found comment belongs to another feedback.
        var removed = fresh.stream()
                .filter(copy -> mayTakeBack(row, copy, true))
                .map(FeedbackCopy::getId)
                .toList();
        int count = rows.askRemoval(ws, row.getId(), ids);
        corrections.remove(ws, row.getId(), ids, removed);
        return count;
    }

    /** A mark concerns only the words of this feedback. A removal or withdrawal also covers an earlier post. */
    public boolean mayTakeBack(Feedback row, FeedbackCopy copy, boolean explicit) {
        if (!copy.located()) return true;
        long ws = row.getWorkspaceId();
        if (rows.otherFeedbackRecords(ws, row.getId(), Objects.requireNonNull(copy.getEditedRef()))) return false;
        if (explicit) return true;
        String marker = copy.getObservedMarker();
        if (marker == null) return false;
        var written = DeliveryKeys.workMarkerOf(marker).orElse(null);
        Long item = row.getItemId();
        if (written == null || item == null) return false;
        return evidence.work(ws, item)
                .map(work -> new WorkCopyDelivery(ws, work.target(), row.getDeveloperId())
                        .key(
                                FeedbackSendAction.POST,
                                basis.findProblemIds(ws, row.getId()),
                                Objects.requireNonNull(written.gen())))
                .filter(written.key()::equals)
                .isPresent();
    }
}
