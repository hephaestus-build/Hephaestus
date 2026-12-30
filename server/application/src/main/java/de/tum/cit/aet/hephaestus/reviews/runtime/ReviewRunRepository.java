package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface ReviewRunRepository extends JpaRepository<ReviewRun, UUID> {
    @Query("""
        select r.runId from ReviewRun r where r.workspaceId=:workspaceId and r.startAckAt is null
        and r.endedAt is null order by coalesce(r.lastStartAttemptAt,r.queuedAt), r.runId limit 32
        """)
    List<UUID> pending(long workspaceId);

    @Modifying
    @Query("""
        update ReviewRun r set r.lastStartAttemptAt= :at
        where r.workspaceId=:workspaceId and r.runId=:run and r.startAckAt is null and r.endedAt is null
        """)
    int rotate(long workspaceId, UUID run, Instant at);

    interface Audience {
        ReviewAudience getAudience();

        @Nullable
        Long getRequestedById();

        Instant getCreatedAt();
    }

    @Query("""
        select r.audience as audience,r.requestedById as requestedById,r.createdAt as createdAt
        from Review r where r.workspaceId=:workspaceId and r.id=:review
        """)
    Optional<Audience> audience(long workspaceId, UUID review);

    @Query("""
        select distinct t.person from ReviewTarget t where t.workspaceId=:workspaceId
        and t.reviewId=:review and t.person is not null
        """)
    Set<Long> people(long workspaceId, UUID review);

    @Query("select r.reviewId from ReviewRun r where r.workspaceId=:workspaceId and r.runId=:run")
    Optional<UUID> review(long workspaceId, UUID run);

    Optional<ReviewRun> findByWorkspaceIdAndRunId(long workspaceId, UUID runId);

    List<ReviewRun> findByWorkspaceIdAndReviewId(long workspaceId, UUID reviewId);

    @Query("select e.digest from RunEvent e where e.workspaceId=:workspaceId and e.runId=:run and e.position=:position")
    Optional<String> digest(long workspaceId, UUID run, long position);
}
