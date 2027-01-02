package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ReviewRunRepository extends JpaRepository<ReviewRun, UUID> {
    @Query("""
        select r.runId from ReviewRun r where r.workspaceId=:workspaceId and r.endedAt is null
        and (r.startAckAt is null or coalesce(r.lastStartAttemptAt,r.startAckAt) <= :checkBefore)
        order by coalesce(r.lastStartAttemptAt,r.queuedAt), r.runId limit 32
        """)
    List<UUID> pending(long workspaceId, Instant checkBefore);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        update ReviewRun r set r.lastStartAttemptAt= :at
        where r.workspaceId=:workspaceId and r.runId=:run and r.endedAt is null
        """)
    int rotate(long workspaceId, UUID run, Instant at);

    @Query(value = """
        SELECT DISTINCT ON (r.saved_case_id,r.checks->'experiment'->>'mode') a.run_id
        FROM review r JOIN review_assignment a ON a.workspace_id=r.workspace_id AND a.review_id=r.id
        WHERE r.workspace_id=:workspaceId AND r.requested_by_id=:account AND r.kind='TRIAL'
        AND r.saved_case_id IN (:cases) AND r.checks->'experiment'->>'workflow'=:workflow
        AND r.checks->'experiment'->>'version'=:version AND r.checks->'experiment'->>'revision'=:revision
        AND r.checks->'experiment'->>'mode' IN ('full','fault')
        ORDER BY r.saved_case_id,r.checks->'experiment'->>'mode',r.created_at DESC,r.id DESC
        """, nativeQuery = true)
    List<UUID> latest(
            long workspaceId, long account, List<UUID> cases, String workflow, String version, String revision);

    @Query(value = """
        SELECT a.run_id FROM review r JOIN review_assignment a ON a.workspace_id=r.workspace_id AND a.review_id=r.id
        WHERE r.workspace_id=:workspaceId AND r.requested_by_id=:account AND r.kind='TRIAL'
        AND r.status IN ('QUEUED','RUNNING') AND r.checks->'experiment'->>'conversationId'=:conversation
        ORDER BY a.run_id
        """, nativeQuery = true)
    List<UUID> conversationRuns(long workspaceId, long account, String conversation);

    @Query(value = """
        SELECT a.run_id FROM review r JOIN review_assignment a ON a.workspace_id=r.workspace_id AND a.review_id=r.id
        WHERE r.workspace_id=:workspaceId AND r.requested_by_id=:account AND r.kind='TRIAL'
        AND r.saved_case_id=:saved AND r.checks->'experiment'->>'practiceVersion'=:practiceVersion
        ORDER BY r.created_at DESC,r.id DESC LIMIT 2
        """, nativeQuery = true)
    List<UUID> recent(long workspaceId, long account, UUID saved, String practiceVersion);

    /** The newest full test of each case and practice version, for each of these workflow versions. */
    @Query(value = """
        SELECT DISTINCT ON (r.saved_case_id,r.checks->'experiment'->>'practiceVersion',r.checks->'experiment'->>'version')
          a.run_id
        FROM review r JOIN review_assignment a ON a.workspace_id=r.workspace_id AND a.review_id=r.id
        WHERE r.workspace_id=:workspaceId AND r.saved_case_id IN (:cases)
        AND r.checks->'experiment'->>'workflow'=:workflow AND r.checks->'experiment'->>'version' IN (:versions)
        AND r.checks->'experiment'->>'mode'='full'
        ORDER BY r.saved_case_id,r.checks->'experiment'->>'practiceVersion',r.checks->'experiment'->>'version',
          r.created_at DESC,r.id DESC
        """, nativeQuery = true)
    List<UUID> newestTests(long workspaceId, List<UUID> cases, String workflow, List<String> versions);

    /** Whether a test of this case judged this practice for this account in this role. */
    @Query("""
        select count(t)>0 from ReviewTarget t join Review r on r.workspaceId=t.workspaceId and r.id=t.reviewId
        where t.workspaceId=:workspaceId and r.savedCaseId=:saved and t.practiceId=:practice
        and t.person=:person and t.role=:role
        """)
    boolean tested(long workspaceId, UUID saved, long practice, long person, String role);

    /**
     * The run that a new run of the workflow on the item continues: the newest ended one that gave an answer, by the order
     * of the reviews. A test continues nothing and nothing continues a test.
     */
    @Query(value = """
        SELECT a.run_id FROM review r JOIN review_assignment a ON a.workspace_id=r.workspace_id AND a.review_id=r.id
        WHERE r.workspace_id=:workspaceId AND r.item_id=:item AND r.id<>:review AND r.kind='ITEM'
          AND r.status<>'CANCELLED' AND a.ended_at IS NOT NULL AND a.workflow_version->>'workflow'=:workflow
          AND EXISTS (SELECT 1 FROM reviews.review_workflow w WHERE w.workspace_id=a.workspace_id
            AND w.review_id=a.review_id AND w.workflow_key=:workflow AND w.state='ANSWERED')
        ORDER BY r.ordered_at DESC, a.queued_at DESC, a.run_id LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> earlier(long workspaceId, long item, UUID review, String workflow);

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

    @Query(value = "SELECT DISTINCT account_id FROM public.review_people(:workspaceId,:review)", nativeQuery = true)
    Set<Long> people(long workspaceId, UUID review);

    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM public.review_people(:workspaceId,:review) WHERE account_id=:account AND role='AUTHOR')
        """, nativeQuery = true)
    boolean isAuthor(long workspaceId, UUID review, long account);

    @Query("select r.reviewId from ReviewRun r where r.workspaceId=:workspaceId and r.runId=:run")
    Optional<UUID> review(long workspaceId, UUID run);

    Optional<ReviewRun> findByWorkspaceIdAndRunId(long workspaceId, UUID runId);

    List<ReviewRun> findByWorkspaceIdAndReviewId(long workspaceId, UUID reviewId);

    List<ReviewRun> findByWorkspaceIdAndEndedAtIsNull(long workspaceId);

    @Query("select e.digest from RunEvent e where e.workspaceId=:workspaceId and e.runId=:run and e.position=:position")
    Optional<String> digest(long workspaceId, UUID run, long position);

    @Query(value = """
        SELECT * FROM run_event WHERE workspace_id=:workspaceId AND run_id=:run
          AND event->>'kind'='progress' AND event->'progress'->'detail'->>'id'=:detail
        ORDER BY position DESC LIMIT 1
        """, nativeQuery = true)
    Optional<RunEvent> step(long workspaceId, UUID run, String detail);

    @Query("select e from RunEvent e where e.workspaceId=:workspaceId and e.runId=:run order by e.position")
    List<RunEvent> events(long workspaceId, UUID run);

    interface Address {
        UUID getReviewId();

        UUID getRunId();

        ReviewAudience getAudience();
    }

    @Query("""
        select r.id as reviewId,a.runId as runId,r.audience as audience from ReviewRun a
        join Review r on r.workspaceId=a.workspaceId and r.id=a.reviewId
        where a.workspaceId=:workspaceId and (:practice is null or
            (r.origin=de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin.TRIAL
            and exists (select 1 from ReviewPractice p where p.workspaceId=a.workspaceId
                and p.reviewId=r.id and p.practiceId=:practice)))
        """)
    List<Address> addresses(long workspaceId, @Nullable Long practice);
}
