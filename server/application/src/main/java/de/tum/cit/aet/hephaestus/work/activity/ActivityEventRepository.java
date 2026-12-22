package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Write and maintenance access to the activity ledger; the read model lives in {@code activity.overview}. */
@Repository
public interface ActivityEventRepository extends JpaRepository<ActivityEvent, UUID> {
    String REPLY_ONLY_REVIEW = """
            r.state IN ('COMMENTED','DISMISSED') AND coalesce(r.body,'') !~ '[^[:space:]]'
            AND EXISTS (SELECT 1 FROM pull_request_review_comment c
                WHERE c.review_id=r.id AND c.in_reply_to_id IS NOT NULL)
            AND NOT EXISTS (SELECT 1 FROM pull_request_review_comment c
                WHERE c.review_id=r.id AND c.in_reply_to_id IS NULL)
            """;

    @WorkspaceAgnostic("Review identity is instance-global; the caller writes only its authenticated workspace")
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM pull_request_review r WHERE r.id=:reviewId AND " + REPLY_ONLY_REVIEW
                    + ")",
            nativeQuery = true)
    boolean isReplyOnlyReview(@Param("reviewId") long reviewId);

    @Modifying
    @Query(value = """
            DELETE FROM activity_event e USING pull_request_review r, pull_request_review_comment comment
            WHERE e.workspace_id=:workspaceId AND e.target_type='review' AND e.target_id=r.id
              AND e.event_type='REVIEW_COMMENTED' AND comment.id=:commentId AND comment.review_id=r.id
              AND (
            """ + REPLY_ONLY_REVIEW + ")", nativeQuery = true)
    int deleteReplyOnlyReviewEvents(@Param("workspaceId") long workspaceId, @Param("commentId") long commentId);

    /**
     * Atomically inserts an activity event if absent.
     *
     * <p>ON CONFLICT DO NOTHING avoids the race where exists() passes but save() fails
     * with DataIntegrityViolationException at commit.
     *
     * @return 1 if inserted, 0 if duplicate (conflict on workspace_id + event_key)
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO activity_event (
            id, event_key, event_type, occurred_at, actor_id,
            workspace_id, repository_id, target_type, target_id, ingested_at
        )
        SELECT :id, :eventKey, :eventType, :occurredAt, :actorId,
            :workspaceId, :repositoryId, :targetType, :targetId, CURRENT_TIMESTAMP
        WHERE NOT EXISTS (
            SELECT 1 FROM identity_restriction s JOIN "user" u
              ON u.provider_id=s.provider_id AND s.kind='ERASED' AND u.native_id::text=s.provider_user_key
            WHERE u.id=:actorId AND s.provider_team_id=''
        )
        ON CONFLICT (workspace_id, event_key) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("eventKey") String eventKey,
            @Param("eventType") String eventType,
            @Param("occurredAt") Instant occurredAt,
            @Param("actorId") @Nullable Long actorId,
            @Param("workspaceId") Long workspaceId,
            @Param("repositoryId") @Nullable Long repositoryId,
            @Param("targetType") String targetType,
            @Param("targetId") Long targetId);

    /**
     * Backfills {@code actor_id} for COMMIT_CREATED events whose actor was unresolved at ingest.
     * Admission uses the commit's stable user reference; names and email addresses are not matched here.
     */
    @WorkspaceAgnostic("Scoped by repository_id (repository belongs to one workspace)")
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query(value = """
        UPDATE activity_event
        SET actor_id = gc.author_id
        FROM git_commit gc
        WHERE activity_event.target_type = 'commit'
          AND activity_event.event_type = 'COMMIT_CREATED'
          AND activity_event.actor_id IS NULL
          AND activity_event.target_id = gc.id
          AND gc.author_id IN (:authorIds)
          AND gc.repository_id = :repositoryId
          AND NOT EXISTS (SELECT 1 FROM identity_restriction s JOIN "user" u
            ON u.provider_id=s.provider_id AND s.kind='ERASED' AND u.native_id::text=s.provider_user_key
            WHERE u.id=gc.author_id AND s.provider_team_id='')
        """, nativeQuery = true)
    int backfillCommitActors(@Param("repositoryId") Long repositoryId, @Param("authorIds") List<Long> authorIds);

    @WorkspaceAgnostic("Repository-bounded ledger maintenance; all selected native authors require write admission")
    @Query(value = """
        SELECT DISTINCT gc.author_id FROM git_commit gc JOIN activity_event e ON e.target_id=gc.id
        WHERE gc.repository_id=:repositoryId AND gc.author_id IS NOT NULL
          AND e.target_type='commit' AND e.event_type='COMMIT_CREATED' AND e.actor_id IS NULL
        ORDER BY gc.author_id
        """, nativeQuery = true)
    List<Long> unresolvedCommitAuthors(@Param("repositoryId") Long repositoryId);

    /** Removes every workspace's facts about a mirror row that no longer exists or names nobody. */
    @WorkspaceAgnostic("Mirror row IDs are instance-global: a removed row is gone in every workspace that recorded it")
    @Modifying
    @Query(
            value = "DELETE FROM activity_event WHERE target_type = :targetType AND target_id = :targetId",
            nativeQuery = true)
    int deleteTargetEvents(@Param("targetType") String targetType, @Param("targetId") long targetId);

    /** Credits every workspace's facts about a mirror row to the person who the row now names. */
    @WorkspaceAgnostic(
            "Mirror row IDs are instance-global: a corrected row is corrected in every workspace that recorded it")
    @Modifying
    @Query(
            value = "UPDATE activity_event SET actor_id = :actorId WHERE target_type = :targetType"
                    + " AND target_id = :targetId",
            nativeQuery = true)
    int moveTargetEvents(
            @Param("targetType") String targetType, @Param("targetId") long targetId, @Param("actorId") long actorId);

    @Modifying
    @Query(
            value =
                    "DELETE FROM activity_event WHERE workspace_id = :workspaceId AND repository_id IN (:repositoryIds)",
            nativeQuery = true)
    int deleteByWorkspaceIdAndRepositoryIds(
            @Param("workspaceId") long workspaceId, @Param("repositoryIds") Collection<Long> repositoryIds);

    @WorkspaceAgnostic(
            "Instance-wide repository exclusion finds the workspaces that hold its Activity; each withdraws under its own lock")
    @Query(
            value = "SELECT DISTINCT workspace_id FROM activity_event WHERE repository_id IN (:repositoryIds)",
            nativeQuery = true)
    List<Long> findWorkspaceIdsByRepositoryIds(@Param("repositoryIds") Collection<Long> repositoryIds);

    @Query(value = "SELECT COUNT(*) FROM activity_event WHERE workspace_id = :workspaceId", nativeQuery = true)
    long countByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Modifying
    @Transactional
    @Query(value = "DELETE FROM activity_event WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);
}
