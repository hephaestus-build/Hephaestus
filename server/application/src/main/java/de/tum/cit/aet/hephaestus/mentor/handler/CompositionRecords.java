package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.composition.CompositionRecord;
import de.tum.cit.aet.hephaestus.mentor.composition.CompositionRecordRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one writer of the composition record: what the Mentor's composition of a review job decided about the public
 * review and the private pieces. A write joins the transaction that writes the feedback it describes. Each call binds
 * the workspace, as the record's row security requires.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class CompositionRecords {
    private final CompositionRecordRepository records;
    private final ReviewAssignmentStore reviews;
    private final OwnerScope owners;

    /** Whether any job of the review had its public composition accepted. */
    @Transactional(readOnly = true)
    public boolean publicReviewed(long workspaceId, UUID reviewId) {
        owners.ofWorkspaceJob(workspaceId);
        return accepted(workspaceId, reviewId);
    }

    /** The digest of the public package that this job accepted, or null when it accepted none. */
    @Transactional(readOnly = true)
    public @Nullable String publicDigest(long workspaceId, UUID jobId) {
        owners.ofWorkspaceJob(workspaceId);
        return records.findByWorkspaceIdAndJobId(workspaceId, jobId)
                .map(CompositionRecord::getPublicReviewDigest)
                .orElse(null);
    }

    /**
     * Records that this job accepted a public package. The review keeps the time of its first acceptance; every job
     * keeps its own digest. The attempt is fenced as it is for any write of product proof.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publicReviewAccepted(
            long workspaceId, UUID reviewId, UUID jobId, int attempt, Instant acceptedAt, String digest) {
        owners.ofWorkspaceJob(workspaceId);
        var fence = reviews.fence(workspaceId, reviewId, jobId, attempt);
        if (fence.kind() != ReviewKind.ITEM)
            throw new IllegalArgumentException("Only an item review has a public composition.");
        if (!accepted(workspaceId, reviewId)) {
            if (acceptedAt.isBefore(fence.createdAt()))
                throw new IllegalArgumentException("Public acceptance cannot precede the review request.");
            records.save(CompositionRecord.accepted(workspaceId, reviewId, acceptedAt.truncatedTo(ChronoUnit.MICROS)));
        }
        recordOf(workspaceId, reviewId, jobId).setPublicReviewDigest(digest);
    }

    /** The latest preparation time for this job and destination. Each person’s prepared rows decide their progress. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void privatePrepared(
            long workspaceId, UUID reviewId, UUID jobId, FeedbackDestination destination, Instant preparedAt) {
        owners.ofWorkspaceJob(workspaceId);
        var record = recordOf(workspaceId, reviewId, jobId);
        switch (destination) {
            case PRACTICE_PAGE -> record.setPracticePagePreparedAt(preparedAt);
            case CONVERSATION -> record.setConversationPreparedAt(preparedAt);
            default -> throw new IllegalArgumentException("Only a private destination is prepared privately.");
        }
    }

    private boolean accepted(long workspaceId, UUID reviewId) {
        return records.findFirstByWorkspaceIdAndReviewIdAndPublicReviewAtIsNotNull(workspaceId, reviewId)
                .isPresent();
    }

    private CompositionRecord recordOf(long workspaceId, UUID reviewId, UUID jobId) {
        return records.findByWorkspaceIdAndJobId(workspaceId, jobId)
                .orElseGet(() -> records.save(CompositionRecord.forJob(workspaceId, reviewId, jobId)));
    }
}
