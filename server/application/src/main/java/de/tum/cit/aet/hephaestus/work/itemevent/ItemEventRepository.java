package de.tum.cit.aet.hephaestus.work.itemevent;

import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ItemEventRepository extends JpaRepository<ItemEvent, UUID> {
    /** Only a kept record expires; a statement that none was kept holds no words and names no person. */
    String RECORD_EXPIRY = "CASE WHEN CAST(:evidence AS jsonb)->'unretained' IS NULL "
            + "THEN CAST(:evidenceExpiresAt AS timestamptz) END";

    Optional<ItemEvent> findByIdAndWorkspaceId(UUID id, long workspaceId);

    Optional<ItemEvent> findByWorkspaceIdAndItemIdAndNameAndItemVersion(
            long workspaceId, long itemId, String name, String itemVersion);

    boolean existsByWorkspaceIdAndItemIdAndNameAndItemVersion(
            long workspaceId, long itemId, String name, String itemVersion);

    Optional<ItemEvent> findByWorkspaceIdAndItemIdAndNameAndSourceKey(
            long workspaceId, long itemId, String name, String sourceKey);

    /** The source key of the newest occasion of this name. Null if there is none, or if it has no key. */
    @Query(value = """
            SELECT source_key FROM item_event
            WHERE workspace_id = :workspaceId AND item_id = :itemId AND name = :name
            ORDER BY occurred_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    @Nullable
    String findNewestSourceKey(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("name") String name);

    @Modifying
    @Query(
            value =
                    "INSERT INTO item_event(id, workspace_id, item_id, name, item_version, source_key, occurred_at, found_by, actor_user_id, requested_by_id, state, decided_at, evidence, evidence_expires_at) VALUES (:id, :workspaceId, :itemId, :name, :itemVersion, :sourceKey, :occurredAt, :foundBy, :actorUserId, :requestedById, 'RECORDED', :now, CAST(:evidence AS jsonb), "
                            + RECORD_EXPIRY + ") ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("name") String name,
            @Param("itemVersion") String itemVersion,
            @Param("sourceKey") @Nullable String sourceKey,
            @Param("occurredAt") Instant occurredAt,
            @Param("foundBy") String foundBy,
            @Param("actorUserId") @Nullable Long actorUserId,
            @Param("requestedById") @Nullable Long requestedById,
            @Param("now") Instant now,
            @Param("evidence") @Nullable String evidence,
            @Param("evidenceExpiresAt") @Nullable Instant evidenceExpiresAt);

    /** An occasion that is decided in its first write, so it is never open. */
    record SettledOccasion(
            UUID id,
            long workspaceId,
            long itemId,
            String name,
            @Nullable String sourceKey,
            Instant occurredAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            ItemEventState state,
            ReviewRequestReason reason,
            Instant decidedAt) {}

    @Modifying
    @Query(value = """
        INSERT INTO item_event(id, workspace_id, item_id, name, source_key, occurred_at, found_by, actor_user_id,
                               state, reason, decided_at)
        VALUES (:#{#row.id()}, :#{#row.workspaceId()}, :#{#row.itemId()}, :#{#row.name()},
                CAST(:#{#row.sourceKey()} AS text), :#{#row.occurredAt()}, :#{#row.foundBy().name()},
                CAST(:#{#row.actorUserId()} AS bigint), :#{#row.state().name()}, :#{#row.reason().name()},
                :#{#row.decidedAt()})
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    int insertSettledIfAbsent(@Param("row") SettledOccasion row);

    /** Records an occasion with no pinned version once per name and fence; the caller holds the item lock. */
    @Modifying
    @Query(
            value =
                    "INSERT INTO item_event(id, workspace_id, item_id, name, item_version, pending_fence, source_key, occurred_at, found_by, actor_user_id, state, decided_at, retry_at, evidence, evidence_expires_at) "
                            + "SELECT :id, :workspaceId, :itemId, :name, NULL, :fence, :sourceKey, :occurredAt, :foundBy, :actorUserId, 'RECORDED', :now, :retryAt, CAST(:evidence AS jsonb), "
                            + RECORD_EXPIRY + " "
                            + "WHERE NOT EXISTS (SELECT 1 FROM item_event e WHERE e.workspace_id = :workspaceId AND e.item_id = :itemId AND e.name = :name "
                            + "AND e.item_version IS NULL AND e.pending_fence = :fence) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int insertUnresolvedIfAbsent(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("name") String name,
            @Param("fence") String fence,
            @Param("sourceKey") @Nullable String sourceKey,
            @Param("occurredAt") Instant occurredAt,
            @Param("foundBy") String foundBy,
            @Param("actorUserId") @Nullable Long actorUserId,
            @Param("now") Instant now,
            @Param("retryAt") Instant retryAt,
            @Param("evidence") @Nullable String evidence,
            @Param("evidenceExpiresAt") @Nullable Instant evidenceExpiresAt);

    /**
     * The evidence of exactly this occasion of this item: its record, or the reason it keeps none, with its expiry.
     * Any other workspace, item or event reads nothing.
     */
    @Query(
            value = "SELECT " + EVIDENCE_COLUMNS
                    + " FROM item_event WHERE workspace_id = :workspaceId AND item_id = :itemId AND id = :id",
            nativeQuery = true)
    Optional<EvidenceRow> findEvidence(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("id") UUID id);

    String EVIDENCE_COLUMNS = "item_version AS itemVersion, name AS name, source_key AS sourceKey, "
            + "evidence IS NOT NULL AS retained, "
            + "CASE WHEN evidence->'unretained' IS NULL THEN CAST(evidence AS text) END AS evidence, "
            + "evidence->>'unretained' AS unretained, evidence_expires_at AS evidenceExpiresAt";

    interface EvidenceRow {
        @Nullable
        String getItemVersion();

        String getName();

        @Nullable
        String getSourceKey();

        /** False for an occasion recorded before its source retained evidence, or by a source that retains none. */
        boolean getRetained();

        @Nullable
        String getEvidence();

        @Nullable
        String getUnretained();

        @Nullable
        Instant getEvidenceExpiresAt();
    }

    /**
     * Replaces the retained records on an item by a statement of why they are gone; the occasions stay. Each keeps its
     * fixed expiry, which names no person, so no copy made from the record outlives it.
     */
    @Modifying
    @Query(
            value =
                    "UPDATE item_event SET evidence = jsonb_build_object('unretained', CAST(:reason AS text)) "
                            + "WHERE workspace_id = :workspaceId AND item_id = :itemId AND evidence IS NOT NULL AND evidence->'unretained' IS NULL",
            nativeQuery = true)
    int forgetItemEvidence(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reason") String reason);

    @Modifying
    @Query(
            value =
                    "UPDATE item_event SET evidence = jsonb_build_object('unretained', CAST(:reason AS text)) "
                            + "WHERE workspace_id = :workspaceId AND name LIKE :prefix AND evidence IS NOT NULL AND evidence->'unretained' IS NULL",
            nativeQuery = true)
    int forgetWorkspaceEvidence(
            @Param("workspaceId") long workspaceId, @Param("prefix") String prefix, @Param("reason") String reason);

    /**
     * Replaces expired retained records by a statement that they expired, also on an occasion a review still
     * references; the occasion itself stays with its expiry. Only records that still keep words are selected, so a
     * statement is never rewritten.
     */
    @Modifying
    @Query(
            value = "UPDATE item_event SET evidence = jsonb_build_object('unretained', 'EXPIRED') "
                    + "WHERE id IN (SELECT e.id FROM item_event e WHERE e.evidence_expires_at <= :now "
                    + "AND e.evidence IS NOT NULL AND e.evidence->'unretained' IS NULL "
                    + "ORDER BY e.evidence_expires_at, e.id LIMIT :limit FOR UPDATE SKIP LOCKED)",
            nativeQuery = true)
    @WorkspaceAgnostic("Background reaper removes expired evidence across workspaces; each row keeps its workspace")
    int forgetExpiredEvidence(@Param("now") Instant now, @Param("limit") int limit);

    /** For the removal of a workspace, after its reviews. */
    @Modifying
    @Query("DELETE FROM ItemEvent e WHERE e.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    Optional<ItemEvent> findByWorkspaceIdAndItemIdAndNameAndItemVersionIsNullAndPendingFence(
            long workspaceId, long itemId, String name, String pendingFence);

    /** Metadata of the open occasions without a version; their retained records are not read here. */
    @Query(
            value =
                    "SELECT id, name, state, pending_fence AS pendingFence FROM item_event WHERE workspace_id = :workspaceId AND item_id = :itemId "
                            + "AND item_version IS NULL AND state IN ('RECORDED','WAITING') ORDER BY occurred_at, id",
            nativeQuery = true)
    List<UnresolvedRow> findUnresolved(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    interface UnresolvedRow {
        UUID getId();

        String getName();

        String getState();

        @Nullable
        String getPendingFence();
    }

    /**
     * Pins the version and replaces retained evidence with its completed record. Null and durable removal statements
     * survive even when completion read an earlier record; the expiry never moves.
     */
    @Modifying
    @Query(
            value = "UPDATE item_event SET item_version = :itemVersion, "
                    + "evidence = CASE WHEN evidence IS NULL OR evidence -> 'unretained' IS NOT NULL "
                    + "THEN evidence ELSE CAST(:evidence AS jsonb) END "
                    + "WHERE workspace_id = :workspaceId AND id = :id AND item_version IS NULL "
                    + "AND state IN ('RECORDED','WAITING') AND occurred_at > :deadlineCutoff",
            nativeQuery = true)
    int pin(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("itemVersion") String itemVersion,
            @Param("evidence") @Nullable String evidence,
            @Param("deadlineCutoff") Instant deadlineCutoff);

    /** The retained record of an occasion that waits for its version, as stored, with its expiry. */
    @Query(
            value = "SELECT " + EVIDENCE_COLUMNS
                    + " FROM item_event WHERE workspace_id = :workspaceId AND id = :id AND item_version IS NULL",
            nativeQuery = true)
    Optional<EvidenceRow> findPendingEvidence(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    // A null retry time is due now, including on unresolved occasions that an earlier release recorded.
    @Query(value = """
        SELECT id, workspace_id AS workspaceId, item_id AS itemId, item_version IS NULL AS unpinned
        FROM item_event
        WHERE state IN ('RECORDED', 'WAITING') AND (retry_at IS NULL OR retry_at <= :now)
        ORDER BY occurred_at, id FOR UPDATE SKIP LOCKED LIMIT :limit
        """, nativeQuery = true)
    @WorkspaceAgnostic("Background reaper claims due events across workspaces and preserves each event workspace")
    List<RetryableEvent> claimDue(@Param("now") Instant now, @Param("limit") int limit);

    interface RetryableEvent extends DueEvent {
        boolean getUnpinned();
    }

    interface DueEvent {
        UUID getId();

        long getWorkspaceId();

        long getItemId();
    }

    /** The pinned occasions of the item that no review started and none withheld yet, oldest first. */
    @Query(
            value =
                    "SELECT id, name, item_version AS itemVersion, state, reason, occurred_at AS occurredAt, decided_at AS decidedAt "
                            + "FROM item_event WHERE workspace_id = :workspaceId AND item_id = :itemId AND item_version IS NOT NULL "
                            + "AND state IN ('RECORDED','WAITING') ORDER BY occurred_at, id",
            nativeQuery = true)
    List<OpenRow> findOpen(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** Locks the selected occasions in one order before a review settles its window. */
    @Query(value = """
        SELECT id, name, item_version AS itemVersion, state, reason, occurred_at AS occurredAt, decided_at AS decidedAt
        FROM item_event
        WHERE workspace_id = :workspaceId AND item_id = :itemId AND id IN (:ids)
          AND item_version IS NOT NULL AND state IN ('RECORDED', 'WAITING')
        ORDER BY id FOR UPDATE
        """, nativeQuery = true)
    List<OpenRow> lockOpen(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("ids") Collection<UUID> ids);

    interface OpenRow {
        UUID getId();

        String getName();

        String getItemVersion();

        String getState();

        @Nullable
        String getReason();

        Instant getOccurredAt();

        Instant getDecidedAt();
    }

    /**
     * Holds open occasions of the item in its window, waiting for {@code reason} until {@code until}. An occasion that
     * already waits in the window keeps the moment it joined, so the cap counts from the window's first occasion.
     */
    @Modifying
    @Query(
            value =
                    "UPDATE item_event SET decided_at = CASE WHEN state = 'WAITING' AND reason IN ('QUIET_WINDOW','REVIEW_IN_PROGRESS') "
                            + "THEN decided_at ELSE :now END, "
                            + "state = 'WAITING', reason = :reason, retry_at = :until "
                            + "WHERE workspace_id = :workspaceId AND item_id = :itemId AND id IN (:ids) AND state IN ('RECORDED','WAITING')",
            nativeQuery = true)
    int hold(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("ids") Collection<UUID> ids,
            @Param("reason") String reason,
            @Param("now") Instant now,
            @Param("until") Instant until);

    /** One waiting occasion of each item whose quiet window has closed, oldest window first. */
    @Query(value = """
        SELECT due.id, due.workspace_id AS "workspaceId", due.item_id AS "itemId", i.kind AS "itemKind"
        FROM (
            SELECT DISTINCT ON (workspace_id, item_id) id, workspace_id, item_id, retry_at
            FROM item_event
            WHERE state = 'WAITING' AND reason IN ('QUIET_WINDOW', 'REVIEW_IN_PROGRESS') AND retry_at <= :now
            ORDER BY workspace_id, item_id, retry_at, id
        ) due
        JOIN item i ON i.id = due.item_id AND i.workspace_id = due.workspace_id
        ORDER BY due.retry_at, due.id LIMIT :limit
        """, nativeQuery = true)
    @WorkspaceAgnostic(
            "The quiet window closer finds closed windows across workspaces and preserves each event workspace")
    List<ClosedWindow> findClosedWindows(@Param("now") Instant now, @Param("limit") int limit);

    interface ClosedWindow extends DueEvent {
        String getItemKind();
    }

    /** Moves the end of the item's window, so an edge that fails is offered again later and not at once. */
    @Modifying
    @Query(
            value = "UPDATE item_event SET retry_at = :retryAt WHERE workspace_id = :workspaceId AND item_id = :itemId "
                    + "AND state = 'WAITING' AND reason IN ('QUIET_WINDOW','REVIEW_IN_PROGRESS')",
            nativeQuery = true)
    int postponeWindow(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("retryAt") Instant retryAt);

    record Decision(
            ItemEventState from,
            ItemEventState to,
            @Nullable ReviewRequestReason reason,
            Instant at,
            @Nullable Instant retryAt) {}

    @Modifying
    @Query("UPDATE ItemEvent e SET e.state = :#{#decision.to()}, e.reason = :#{#decision.reason()}, "
            + "e.decidedAt = :#{#decision.at()}, e.retryAt = :#{#decision.retryAt()} "
            + "WHERE e.workspaceId = :workspaceId AND e.id = :id AND e.state = :#{#decision.from()}")
    int decide(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("decision") Decision decision);

    @Modifying
    @Query(
            "UPDATE ItemEvent e SET e.lastAttemptedAt = :now, e.retryAt = :retryAt WHERE e.workspaceId = :workspaceId AND e.id = :id AND e.state IN (de.tum.cit.aet.hephaestus.work.spi.ItemEventState.RECORDED, de.tum.cit.aet.hephaestus.work.spi.ItemEventState.WAITING)")
    int attempted(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("now") Instant now,
            @Param("retryAt") Instant retryAt);

    @Modifying
    @Query(value = """
        WITH due AS MATERIALIZED (
            SELECT id FROM item_event WHERE state IN ('RECORDED', 'WAITING') AND occurred_at <= :before
            FOR UPDATE SKIP LOCKED
        )
        UPDATE item_event SET state = 'EXPIRED',
            reason = CASE WHEN item_event.reason IN ('CONSENT_WITHHELD', 'COMMIT_AUTHOR_UNKNOWN', 'COMMITS_UNREADABLE')
                THEN item_event.reason ELSE :#{#reason.name()} END,
            decided_at = :now, retry_at = NULL
        FROM due WHERE item_event.id = due.id
        """, nativeQuery = true)
    @WorkspaceAgnostic("Background reaper expires pending events across workspaces at the configured deadline")
    int expire(@Param("before") Instant before, @Param("now") Instant now, @Param("reason") ReviewRequestReason reason);

    @Modifying
    @Query(
            value =
                    "DELETE FROM item_event WHERE id IN (SELECT e.id FROM item_event e WHERE e.state IN ('STARTED','WITHHELD','EXPIRED') AND e.decided_at < :before AND NOT EXISTS (SELECT 1 FROM review r WHERE r.workspace_id=e.workspace_id AND r.event_id=e.id) ORDER BY e.decided_at,e.id LIMIT :limit)",
            nativeQuery = true)
    @WorkspaceAgnostic("Background reaper removes only retained terminal events without a review reference")
    int deleteUnreferenced(@Param("before") Instant before, @Param("limit") int limit);

    @Query(value = """
        SELECT CAST(id AS text) AS id, COALESCE(reason, state) AS state, CASE
            WHEN NOT :reviewsEnabled
            THEN occurred_at + make_interval(secs => :lapseSeconds)
            WHEN retry_at IS NOT NULL
            THEN LEAST(retry_at, occurred_at + make_interval(secs => :lapseSeconds))
            END AS "futureDueAt"
          FROM item_event WHERE state IN ('RECORDED', 'WAITING')
           AND workspace_id IN (:workspaceIds)
        """, nativeQuery = true)
    List<EvaluationWork.Row> findEvaluationWork(
            @Param("workspaceIds") List<Long> workspaceIds,
            @Param("lapseSeconds") long lapseSeconds,
            @Param("reviewsEnabled") boolean reviewsEnabled);
}
