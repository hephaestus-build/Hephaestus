package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.ReviewNotes;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface FeedbackResponseRepository extends JpaRepository<FeedbackResponse, UUID>, ReviewNotes {

    @Override
    default String table() {
        return "feedback_response";
    }

    @Override
    @Query(
            value =
                    "SELECT comment FROM feedback_response WHERE workspace_id=:workspaceId AND account_id=:account AND comment IS NOT NULL",
            nativeQuery = true)
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<String> authoredWords(long workspaceId, long account);

    @Override
    @Query(
            value =
                    "SELECT id, comment AS words FROM feedback_response WHERE workspace_id=:workspaceId AND comment IS NOT NULL",
            nativeQuery = true)
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<Note> notes(long workspaceId);

    @Override
    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
        UPDATE feedback_response SET comment='[erased]' WHERE workspace_id=:workspaceId AND id IN (:ids)
        """, nativeQuery = true)
    int eraseWords(long workspaceId, List<UUID> ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO feedback_response (id, workspace_id, account_id, recurring_feedback_id, comment_key, finding_version_id, resolution, usefulness, comment,
                                       admins_may_read, created_at)
        VALUES (:id, :workspaceId, :accountId, :recurringFeedbackId, :commentKey, :findingVersionId, :resolution, :usefulness, :comment,
                :adminsMayRead, clock_timestamp())
        """, nativeQuery = true)
    void append(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("recurringFeedbackId") @Nullable UUID recurringFeedbackId,
            @Param("commentKey") @Nullable String commentKey,
            @Param("findingVersionId") @Nullable UUID findingVersionId,
            @Param("resolution") @Nullable String resolution,
            @Param("usefulness") @Nullable String usefulness,
            @Param("comment") @Nullable String comment,
            @Param("adminsMayRead") boolean adminsMayRead);

    Optional<FeedbackResponse> findByIdAndWorkspaceId(UUID id, long workspaceId);

    @Query(value = """
        SELECT r.finding_id, r.id, r.resolution, r.usefulness, r.comment, r.admins_may_read, r.created_at
          FROM finding_response r WHERE r.workspace_id = :workspaceId AND r.finding_id = :findingId
         ORDER BY r.created_at DESC, r.id::text DESC LIMIT 1
        """, nativeQuery = true)
    Optional<CurrentResponse> findCurrent(@Param("workspaceId") long workspaceId, @Param("findingId") UUID findingId);

    @Query(value = """
        SELECT DISTINCT ON (r.finding_id) r.finding_id, r.id, r.resolution, r.usefulness, r.comment, r.admins_may_read, r.created_at
          FROM finding_response r
         WHERE r.workspace_id = :workspaceId AND r.finding_id IN (:findingIds)
         ORDER BY r.finding_id, r.created_at DESC, r.id::text DESC
        """, nativeQuery = true)
    List<CurrentResponse> findCurrent(
            @Param("workspaceId") long workspaceId, @Param("findingIds") Collection<UUID> findingIds);

    /** What the person answered last to each of these feedbacks on the practice page. */
    @Query(value = """
        SELECT DISTINCT ON (r.recurring_feedback_id) r.recurring_feedback_id, r.id, r.resolution, r.usefulness, r.comment, r.admins_may_read, r.created_at
          FROM feedback_response r
         WHERE r.workspace_id = :workspaceId AND r.recurring_feedback_id IN (:ids)
         ORDER BY r.recurring_feedback_id, r.created_at DESC, r.id DESC
        """, nativeQuery = true)
    List<CurrentResponse> findCurrentOnPage(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** What the person had answered to each of these feedbacks when newer feedback replaced it. */
    @Query(value = """
        SELECT DISTINCT ON (r.recurring_feedback_id) r.recurring_feedback_id, r.id, r.resolution, r.usefulness, r.comment, r.admins_may_read, r.created_at
          FROM feedback_response r
          JOIN recurring_feedback newer ON newer.workspace_id = r.workspace_id AND newer.replaces_id = r.recurring_feedback_id
         WHERE r.workspace_id = :workspaceId AND r.recurring_feedback_id IN (:ids) AND r.created_at < newer.prepared_at
         ORDER BY r.recurring_feedback_id, r.created_at DESC, r.id DESC
        """, nativeQuery = true)
    List<CurrentResponse> findAtReplacement(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** When the developer first marked each feedback addressed or not applicable, at or before {@code until}. */
    @Query(value = """
        SELECT finding_id AS findingId,min(created_at) AS createdAt FROM finding_response
        WHERE workspace_id=:ws AND finding_id IN (:ids) AND resolution IN ('ADDRESSED','NOT_APPLICABLE')
          AND created_at<=:until GROUP BY finding_id
        """, nativeQuery = true)
    List<Addressed> addressed(long ws, Collection<UUID> ids, Instant until);

    @WorkspaceAgnostic("Retention finds the workspaces first; each workspace deletes in its own transaction")
    @Query(value = "SELECT w FROM public.workspaces_with_expired_comment_response(:cutoff) w", nativeQuery = true)
    List<Long> workspacesWithExpired(Instant cutoff);

    /** The answers to comments that no Finding keeps any more. The others go with their Finding. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM feedback_response r WHERE r.workspace_id=:ws AND r.comment_key IS NOT NULL AND r.created_at<=:cutoff
          AND NOT EXISTS (SELECT 1 FROM finding_response f WHERE f.workspace_id=r.workspace_id AND f.id=r.id)
        """, nativeQuery = true)
    int deleteExpired(long ws, Instant cutoff);

    interface Addressed {
        UUID getFindingId();

        Instant getCreatedAt();
    }
}
