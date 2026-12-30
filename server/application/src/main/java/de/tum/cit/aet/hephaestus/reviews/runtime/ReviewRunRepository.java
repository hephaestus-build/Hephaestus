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
        select r.runId from ReviewRun r where r.workspaceId=:workspaceId and r.endedAt is null
        and (r.startAckAt is null or coalesce(r.lastStartAttemptAt,r.startAckAt) <= :checkBefore)
        order by coalesce(r.lastStartAttemptAt,r.queuedAt), r.runId limit 32
        """)
    List<UUID> pending(long workspaceId, Instant checkBefore);

    @Modifying
    @Query("""
        update ReviewRun r set r.lastStartAttemptAt= :at
        where r.workspaceId=:workspaceId and r.runId=:run and r.endedAt is null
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

    @Query(value = """
        SELECT * FROM run_event WHERE workspace_id=:workspaceId AND run_id=:run
          AND event->>'kind'='progress' AND event->'progress'->'detail'->>'id'=:detail
        ORDER BY position DESC LIMIT 1
        """, nativeQuery = true)
    Optional<RunEvent> step(long workspaceId, UUID run, String detail);

    interface Address {
        UUID getReviewId();

        UUID getRunId();

        ReviewAudience getAudience();
    }

    @Query("""
        select r.id as reviewId,a.runId as runId,r.audience as audience from ReviewRun a
        join Review r on r.workspaceId=a.workspaceId and r.id=a.reviewId
        where a.workspaceId=:workspaceId and a.jobId is null and (:practice is null or
            (r.origin=de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin.TRIAL
            and exists (select 1 from ReviewPractice p where p.workspaceId=a.workspaceId
                and p.reviewId=r.id and p.practiceId=:practice)))
        """)
    List<Address> addresses(long workspaceId, @Nullable Long practice);
}
