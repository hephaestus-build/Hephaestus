package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ReviewTargetRepository extends JpaRepository<ReviewTarget, UUID> {
    @Query("""
        select t.runId from ReviewTarget t where t.workspaceId=:workspaceId and t.reviewId=:reviewId and t.resultId=:resultId
        """)
    Optional<UUID> run(long workspaceId, UUID reviewId, UUID resultId);

    interface Receipt {
        UUID getResult();

        UUID getRun();

        Review getReview();
    }

    @Query("""
        select t.resultId as result, t.runId as run, r as review
        from ReviewTarget t join Review r on r.workspaceId=t.workspaceId and r.id=t.reviewId
        join Result x on x.workspaceId=t.workspaceId and x.reviewId=r.id and x.id=t.resultId
        where t.workspaceId=:workspaceId and t.resultId in :ids and t.closedAt is not null and t.closure is not null
          and r.runtimePin is not null and r.runtimeManifestId is not null
          and t.itemId=r.itemId and t.itemId=x.itemId and x.revision=r.itemVersion
          and t.practiceId=x.practiceId and t.practiceVersionId=x.practiceVersionId
          and t.person is not distinct from x.aboutAccountId and t.role is not distinct from x.aboutRole
        order by r.runtimeManifestId,t.runId,t.resultId
        """)
    List<Receipt> receipts(long workspaceId, List<UUID> ids);

    /** A target of an earlier run with the result that closed it. */
    interface Answered {
        UUID getTarget();

        long getPractice();

        @Nullable
        Long getPerson();

        @Nullable
        String getRole();

        UUID getResult();

        String getRevision();
    }

    /** The targets of the run that ended with a result. A result that someone marked incorrect is no start for a new run. */
    @Query("""
        select t.id as target, t.practiceId as practice, t.person as person, t.role as role, x.id as result,
          x.revision as revision
        from ReviewTarget t join Result x on x.workspaceId=t.workspaceId and x.id=t.resultId
        where t.workspaceId=:workspaceId and t.runId=:run and not exists (select 1 from ResultMark m
          where m.workspaceId=x.workspaceId and m.resultId=x.id and m.removedAt is null
          and m.kind=de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind.INCORRECT)
        """)
    List<Answered> answered(long workspaceId, UUID run);

    List<ReviewTarget> findByWorkspaceIdAndReviewIdOrderById(long workspaceId, UUID reviewId);
}
