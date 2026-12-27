package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Locks and deletes whole quiet-edit lineages, never one revision alone (ADR 0184). A withdrawal holds for every later
 * quiet edit, so an edit that outlives its original would show again. A new edit, or any feedback that replaces a
 * revision, shares the key of the row it names, so it commits before the lock or waits until the lineage is gone.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class FeedbackLineages {
    static final int BATCH = 500;

    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final FeedbackCopyCleanupCustody custody;
    private final FeedbackSendQueue sends;
    private final FeedbackCopyLocations locations;
    private final ReviewFeedbackRepository records;
    private final OwnerScope owners;
    private final PlatformTransactionManager transactions;

    /** Workspaces with expired feedback, copy locations or records of what Hephaestus said to a person. */
    @Transactional(readOnly = true)
    public List<Long> workspacesWithExpired(Instant cutoff) {
        var workspaces = new TreeSet<>(feedback.workspacesWithExpiredFeedback(cutoff));
        workspaces.addAll(locations.workspacesWithExpired(cutoff));
        workspaces.addAll(records.workspacesWithExpired(cutoff));
        return List.copyOf(workspaces);
    }

    /**
     * Deletes expired copy locations and each lineage whose newest revision passed {@code cutoff}, and ends the hold
     * of the lineage's uncertain writes. Each batch has its own transaction. A lineage waits while a copy of one of its
     * revisions may still be written, or one of its sends or thread changes has not ended.
     * The places of its copies outside Hephaestus stay for one more retention period (#5584). A person's record of a
     * review goes in the first run after its feedback.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void deleteExpired(long workspaceId, Instant cutoff) {
        var transaction = new TransactionTemplate(transactions);
        locations.deleteExpired(workspaceId, cutoff);
        transaction.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspaceId);
            var _ = records.deleteExpired(workspaceId, cutoff);
        });
        // A lineage that waits stays in the table, so each page starts after the last one.
        UUID after = new UUID(0, 0);
        while (true) {
            UUID from = after;
            var page = transaction.execute(status -> {
                var ids = feedback.expiredIds(workspaceId, cutoff, from, BATCH);
                if (!ids.isEmpty()) deletePage(workspaceId, cutoff, ids);
                return ids;
            });
            if (page == null || page.size() < BATCH) return;
            after = page.getLast();
        }
    }

    private void deletePage(long workspaceId, Instant cutoff, List<UUID> page) {
        var lineages = feedback.lineageIds(workspaceId, array(page));
        var locked = new HashSet<>(
                feedback.lockIds(workspaceId, array(feedback.writtenByDeleteOf(workspaceId, array(lineages)))));
        // A row that came in before the lock has no lock of its own: the next run takes the page.
        if (!locked.containsAll(
                feedback.writtenByDeleteOf(workspaceId, array(feedback.lineageIds(workspaceId, array(page)))))) return;
        // A thread change locks its thread and its copy, not the feedback. Retention never waits for one, because the
        // change may wait for another row of this page. The copies come first, so no thread is added after the threads
        // are locked, and both locks come before the last read of the threads' state.
        var held = new HashSet<>(copies.lockCopiesAndFindHeld(workspaceId, array(lineages)));
        held.addAll(copies.lockThreadsAndFindHeld(workspaceId, array(lineages)));
        var expired = new HashSet<>(feedback.stillExpired(workspaceId, array(lineages), cutoff));
        if (!held.isEmpty()) feedback.lineageIds(workspaceId, array(held)).forEach(expired::remove);
        var sending = sends.current(workspaceId, expired).values().stream()
                .filter(send -> send.getState() != FeedbackSendState.DONE)
                .map(FeedbackSend::getFeedbackId)
                .toList();
        if (!sending.isEmpty()) feedback.lineageIds(workspaceId, array(sending)).forEach(expired::remove);
        if (expired.isEmpty()) return;
        custody.release(workspaceId, expired);
        locations.keepOf(workspaceId, expired);
        copies.erase(workspaceId, expired, false);
    }

    /**
     * Locks the whole lineages of these feedback in the caller's transaction and returns every revision, for the
     * caller to delete together. Refuses while a copy of one may still be written, and ends the hold of their
     * uncertain writes, so the caller deletes every revision in the same transaction. Keeps where their copies are
     * outside Hephaestus.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> lockForErasure(long workspaceId, Collection<UUID> feedbackIds) {
        var lineages = lockRevisions(workspaceId, feedbackIds);
        custody.release(workspaceId, lineages);
        locations.keepOf(workspaceId, lineages);
        return lineages;
    }

    /**
     * Locks every row that the delete of these lineages writes, and returns the revisions. An erasure takes the whole
     * lineage now, so a row that came in before the lock is locked too.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> lock(long workspaceId, Collection<UUID> feedbackIds) {
        return lockRevisions(workspaceId, feedbackIds);
    }

    private List<UUID> lockRevisions(long workspaceId, Collection<UUID> feedbackIds) {
        var locked = new HashSet<UUID>();
        while (true) {
            var lineages = feedback.lineageIds(workspaceId, array(feedbackIds));
            var written = feedback.writtenByDeleteOf(workspaceId, array(lineages));
            if (locked.containsAll(written)) return lineages;
            locked.addAll(feedback.lockIds(workspaceId, array(written)));
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int erase(long workspaceId, Collection<UUID> locked) {
        return copies.erase(workspaceId, locked, false);
    }

    private static UUID[] array(Collection<UUID> ids) {
        return ids.stream().distinct().toArray(UUID[]::new);
    }
}
