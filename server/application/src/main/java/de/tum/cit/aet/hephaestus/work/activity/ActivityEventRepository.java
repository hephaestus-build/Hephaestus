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
public interface ActivityEventRepository extends JpaRepository<ActivityEvent, UUID>, ActivityOwnership {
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
        DELETE FROM activity_event e USING pull_request_review r, pull_request_review_comment comment, (
        """ + CURRENT_OWNER + """
        ) current_owner
        WHERE e.workspace_id=:workspaceId AND e.connection_id=current_owner.connection_id
          AND e.repository_id=:repositoryId AND e.target_type='review' AND e.target_id=r.id
          AND e.event_type='REVIEW_COMMENTED' AND comment.id=:commentId AND comment.review_id=r.id
          AND (
        """ + REPLY_ONLY_REVIEW + ")", nativeQuery = true)
    int deleteReplyOnlyReviewEvents(
            @Param("workspaceId") long workspaceId,
            @Param("repositoryId") long repositoryId,
            @Param("owner") Owner owner,
            @Param("commentId") long commentId);

    @Transactional
    default int insertIfAbsent(
            UUID id,
            String eventKey,
            String eventType,
            Instant occurredAt,
            @Nullable Long actorId,
            Long workspaceId,
            @Nullable Long repositoryId,
            String targetType,
            Long targetId) {
        var proof =
                repositoryId == null ? null : owner(workspaceId, repositoryId).orElse(null);
        if (repositoryId != null && proof == null) return 0;
        return insertIfAbsent(
                id, eventKey, eventType, occurredAt, actorId, workspaceId, repositoryId, targetType, targetId, proof);
    }

    /**
     * Atomically inserts an activity event if absent.
     *
     * <p>ON CONFLICT DO NOTHING avoids the race where exists() passes but save() fails
     * with DataIntegrityViolationException at commit.
     *
     * @return 1 if inserted, 0 if the event already exists or its monitor or actor is no longer admitted
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO activity_event (
            id, event_key, event_type, occurred_at, actor_id,
            workspace_id, connection_id, repository_id, target_type, target_id, ingested_at
        )
        SELECT :id, :eventKey, :eventType, :occurredAt, :actorId,
            :workspaceId, owner.connection_id, :repositoryId, :targetType, :targetId, CURRENT_TIMESTAMP
        FROM (
        """ + CURRENT_OWNER + """
        ) owner
        WHERE NOT EXISTS (
            SELECT 1 FROM person_view p JOIN "user" u
              ON u.provider_id=p.provider_id AND p.refuses_records AND u.native_id::text=p.provider_user_key
            WHERE u.id=:actorId AND p.provider_team_id=''
        )
        ON CONFLICT (workspace_id, connection_id, event_key) DO NOTHING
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
            @Param("targetId") Long targetId,
            @Param("owner") @Nullable Owner owner);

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
            value = "DELETE FROM activity_event WHERE workspace_id = :workspaceId AND repository_id IN (:repositoryIds)"
                    + " AND (CAST(:connectionId AS bigint) IS NULL OR connection_id = :connectionId)",
            nativeQuery = true)
    int deleteByWorkspaceIdAndRepositoryIds(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") @Nullable Long connectionId,
            @Param("repositoryIds") Collection<Long> repositoryIds);

    @WorkspaceAgnostic(
            "Instance-wide repository exclusion finds the workspaces that hold its Activity; each withdraws under its"
                    + " own lock")
    @Query(
            value = "SELECT DISTINCT workspace_id FROM activity_event WHERE repository_id IN (:repositoryIds)",
            nativeQuery = true)
    List<Long> findWorkspaceIdsByRepositoryIds(@Param("repositoryIds") Collection<Long> repositoryIds);

    @Query(value = "SELECT COUNT(*) FROM activity_event WHERE workspace_id = :workspaceId", nativeQuery = true)
    long countByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Modifying
    @Query(value = """
        DELETE FROM activity_event WHERE workspace_id = :workspaceId
          AND connection_id = :connectionId
        """, nativeQuery = true)
    void deleteForConnection(long workspaceId, long connectionId);

    @Modifying
    @Transactional
    @Query(value = "DELETE FROM activity_event WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);
}
