package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ReviewTargetRepository extends JpaRepository<ReviewTarget, UUID> {
    interface Receipt {
        UUID getCheck();

        UUID getRun();

        Review getReview();
    }

    @Query("""
        select t.checkId as check, t.runId as run, r as review
        from ReviewTarget t join Review r on r.workspaceId=t.workspaceId and r.id=t.reviewId
        join ReviewCheck x on x.workspaceId=t.workspaceId and x.reviewId=r.id and x.id=t.checkId
        where t.workspaceId=:workspaceId and t.checkId in :ids and t.closedAt is not null and t.closure is not null
          and r.runtimePin is not null and r.runtimeManifestId is not null
          and t.itemId=r.itemId and t.itemId=x.itemId and x.revision=r.itemVersion
          and t.practiceId=x.practiceId and t.practiceVersionId=x.practiceVersionId
          and t.person is not distinct from x.aboutAccountId and t.role is not distinct from x.aboutRole
        order by r.runtimeManifestId,t.runId,t.checkId
        """)
    List<Receipt> receipts(long workspaceId, List<UUID> ids);

    List<ReviewTarget> findByWorkspaceIdAndReviewIdOrderById(long workspaceId, UUID reviewId);
}
