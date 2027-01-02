package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ItemEventRepository extends JpaRepository<ItemEvent, UUID> {
    Optional<ItemEvent> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /** An event about the item as a whole has no part: null for both the type and the key. */
    Optional<ItemEvent> findByWorkspaceIdAndItemIdAndNameAndItemVersionAndPartTypeAndPartKey(
            long workspaceId,
            long itemId,
            String name,
            String itemVersion,
            @Nullable String partType,
            @Nullable String partKey);

    /** Whether another event of this name, about the same part, holds the version that this event can share with none. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM item_event e JOIN item_event own
              ON own.workspace_id = e.workspace_id AND own.item_id = e.item_id AND own.name = e.name
             AND own.part_type IS NOT DISTINCT FROM e.part_type AND own.part_key IS NOT DISTINCT FROM e.part_key
            WHERE own.workspace_id = :workspaceId AND own.item_id = :itemId AND own.id = :id
              AND e.item_version = :itemVersion AND own.once_per_version AND e.once_per_version)
            """, nativeQuery = true)
    boolean holdsVersion(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("id") UUID id,
            @Param("itemVersion") String itemVersion);

    /** Whether an event of this name holds the version, whatever part it is about. */
    boolean existsByWorkspaceIdAndItemIdAndNameAndItemVersion(
            long workspaceId, long itemId, String name, String itemVersion);

    /** The same for a fence. */
    boolean existsByWorkspaceIdAndItemIdAndNameAndPendingFence(
            long workspaceId, long itemId, String name, String pendingFence);

    Optional<ItemEvent> findByWorkspaceIdAndItemIdAndNameAndSourceKeyAndPartTypeAndPartKey(
            long workspaceId,
            long itemId,
            String name,
            String sourceKey,
            @Nullable String partType,
            @Nullable String partKey);

    /** Null if unseen, false if the opening could neither be pinned nor identified by a fence. */
    @Nullable
    @Query(value = """
            SELECT bool_or(stop_reason IS DISTINCT FROM 'NO_RECORD') FROM item_event
            WHERE workspace_id = :workspaceId AND item_id = :itemId AND name = :name
            """, nativeQuery = true)
    Boolean hasOpeningRecord(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("name") String name);

    /** The last observation in this workspace. A change that lacks its diff base can still have a retained head. */
    @Query(value = """
            SELECT item_version AS version, pending_fence AS fence,
                   CASE WHEN item_version IS NULL THEN evidence->'work'->>'head' END AS head
            FROM item_event WHERE workspace_id = :workspaceId AND item_id = :itemId
            ORDER BY recorded_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    Optional<Observation> latestObservation(long workspaceId, long itemId);

    interface Observation {
        @Nullable
        String getVersion();

        @Nullable
        String getFence();

        @Nullable
        String getHead();
    }

    /** The source key of the newest occasion of this name. Null if there is none, or if it has no key. */
    @Query(value = """
            SELECT source_key FROM item_event
            WHERE workspace_id = :workspaceId AND item_id = :itemId AND name = :name
            ORDER BY recorded_at DESC, id DESC LIMIT 1
            """, nativeQuery = true)
    @Nullable
    String findNewestSourceKey(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("name") String name);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value =
                    "INSERT INTO item_event(id, workspace_id, item_id, name, item_version, source_key, occurred_at, recorded_at, found_by, actor_user_id, requested_by_id, stop_reason, evidence, part_type, part_key, on_behalf_of_user_id, once_per_version) VALUES (:id, :workspaceId, :itemId, :name, :itemVersion, :sourceKey, CAST(:occurredAt AS timestamptz), :recordedAt, :foundBy, :actorUserId, :requestedById, :stop, CAST(:evidence AS jsonb), :partType, :partKey, :onBehalfOfUserId, :oncePerVersion) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("name") String name,
            @Param("itemVersion") String itemVersion,
            @Param("sourceKey") @Nullable String sourceKey,
            @Param("occurredAt") @Nullable Instant occurredAt,
            @Param("recordedAt") Instant recordedAt,
            @Param("foundBy") String foundBy,
            @Param("actorUserId") @Nullable Long actorUserId,
            @Param("requestedById") @Nullable Long requestedById,
            @Param("stop") @Nullable String stop,
            @Param("evidence") @Nullable String evidence,
            @Param("partType") @Nullable String partType,
            @Param("partKey") @Nullable String partKey,
            @Param("onBehalfOfUserId") @Nullable Long onBehalfOfUserId,
            @Param("oncePerVersion") boolean oncePerVersion);

    /** An occasion that is decided in its first write, so it is never open. */
    record SettledOccasion(
            UUID id,
            long workspaceId,
            long itemId,
            String name,
            @Nullable String sourceKey,
            @Nullable Instant occurredAt,
            Instant recordedAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            ItemEventInput.@Nullable Part part,
            boolean oncePerVersion) {}

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO item_event(id, workspace_id, item_id, name, source_key, occurred_at, recorded_at, found_by, actor_user_id, stop_reason, part_type, part_key, once_per_version)
        VALUES (:#{#row.id()}, :#{#row.workspaceId()}, :#{#row.itemId()}, :#{#row.name()},
                CAST(:#{#row.sourceKey()} AS text), CAST(:#{#row.occurredAt()} AS timestamptz), :#{#row.recordedAt()}, :#{#row.foundBy().name()},
                CAST(:#{#row.actorUserId()} AS bigint), 'NO_RECORD',
                CAST(:#{#row.part()?.type()} AS varchar), CAST(:#{#row.part()?.key()} AS text), :#{#row.oncePerVersion()})
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    int insertSettledIfAbsent(@Param("row") SettledOccasion row);

    /**
     * Records an occasion with no pinned version; the caller holds the item lock. An event that a version has once is
     * recorded once per name, part and fence. Any other event is recorded once per source key.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value =
                    "INSERT INTO item_event(id, workspace_id, item_id, name, item_version, pending_fence, source_key, occurred_at, recorded_at, found_by, actor_user_id, stop_reason, pin_due_at, evidence, part_type, part_key, on_behalf_of_user_id, once_per_version) "
                            + "SELECT :id, :workspaceId, :itemId, :name, NULL, :fence, :sourceKey, CAST(:occurredAt AS timestamptz), :recordedAt, :foundBy, :actorUserId, :stop, :retryAt, CAST(:evidence AS jsonb), CAST(:partType AS varchar), CAST(:partKey AS text), CAST(:onBehalfOfUserId AS bigint), :oncePerVersion "
                            + "WHERE NOT EXISTS (SELECT 1 FROM item_event e WHERE :oncePerVersion AND e.workspace_id = :workspaceId AND e.item_id = :itemId AND e.name = :name "
                            + "AND e.item_version IS NULL AND e.pending_fence = :fence "
                            + "AND e.part_type IS NOT DISTINCT FROM CAST(:partType AS varchar) "
                            + "AND e.part_key IS NOT DISTINCT FROM CAST(:partKey AS text)) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int insertUnresolvedIfAbsent(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("name") String name,
            @Param("fence") String fence,
            @Param("sourceKey") @Nullable String sourceKey,
            @Param("occurredAt") @Nullable Instant occurredAt,
            @Param("recordedAt") Instant recordedAt,
            @Param("foundBy") String foundBy,
            @Param("actorUserId") @Nullable Long actorUserId,
            @Param("stop") @Nullable String stop,
            @Param("retryAt") @Nullable Instant retryAt,
            @Param("evidence") @Nullable String evidence,
            @Param("partType") @Nullable String partType,
            @Param("partKey") @Nullable String partKey,
            @Param("onBehalfOfUserId") @Nullable Long onBehalfOfUserId,
            @Param("oncePerVersion") boolean oncePerVersion);

    /**
     * The evidence of exactly this occasion of this item: its record, or the reason it keeps none.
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
            + "evidence->>'unretained' AS unretained";

    interface EvidenceRow {
        @Nullable
        String getItemVersion();

        String getName();

        @Nullable
        String getSourceKey();

        /** False for a source that retains no evidence. */
        boolean getRetained();

        @Nullable
        String getEvidence();

        @Nullable
        String getUnretained();
    }

    /**
     * Replaces the retained records on an item by a statement of why they are gone, and clears the values that its
     * events changed; the occasions stay.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        WITH cleared AS (
            UPDATE item_event_change c SET value = NULL FROM item_event e
            WHERE e.workspace_id = :workspaceId AND e.item_id = :itemId
              AND c.workspace_id = e.workspace_id AND c.event_id = e.id AND c.value IS NOT NULL
        )
        UPDATE item_event SET evidence = jsonb_build_object('unretained', CAST(:reason AS text))
        WHERE workspace_id = :workspaceId AND item_id = :itemId AND evidence IS NOT NULL AND evidence->'unretained' IS NULL
        """, nativeQuery = true)
    int forgetItemEvidence(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reason") String reason);

    /** Only a workspace purge has no connection. Work that another connection reads keeps its evidence and values. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        WITH gone AS (
          SELECT i.workspace_id, i.id FROM item i WHERE i.workspace_id = :workspaceId
          AND (CAST(:connectionId AS bigint) IS NULL OR (
            EXISTS (SELECT FROM item_connection r WHERE r.workspace_id=i.workspace_id AND r.item_id = i.id AND r.connection_id = :connectionId)
            AND NOT EXISTS (SELECT FROM item_connection r WHERE r.workspace_id=i.workspace_id AND r.item_id = i.id AND r.connection_id <> :connectionId)))
          AND i.source_tool IN ('GITHUB','GITLAB')
        ), cleared AS (
          UPDATE item_event_change c SET value = NULL FROM item_event e, gone
          WHERE e.workspace_id = gone.workspace_id AND e.item_id = gone.id
            AND c.workspace_id = e.workspace_id AND c.event_id = e.id AND c.value IS NOT NULL
        )
        UPDATE item_event e SET evidence = jsonb_build_object('unretained', CAST(:reason AS text))
        FROM gone WHERE e.workspace_id = gone.workspace_id AND e.item_id = gone.id
          AND e.evidence IS NOT NULL AND e.evidence->'unretained' IS NULL
        """, nativeQuery = true)
    int forgetScmEvidence(long workspaceId, @Nullable Long connectionId, String reason);

    /** For the removal of a workspace, after its reviews. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM ItemEvent e WHERE e.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    Optional<ItemEvent> findByWorkspaceIdAndItemIdAndNameAndItemVersionIsNullAndPendingFenceAndPartTypeAndPartKey(
            long workspaceId,
            long itemId,
            String name,
            String pendingFence,
            @Nullable String partType,
            @Nullable String partKey);

    /** Metadata of the open occasions without a version; their retained records are not read here. */
    @Query(
            value =
                    "SELECT id, name, pending_fence AS pendingFence FROM item_event WHERE workspace_id = :workspaceId AND item_id = :itemId "
                            + "AND item_version IS NULL AND stop_reason IS NULL AND pin_due_at IS NOT NULL AND recorded_at > :cutoff ORDER BY recorded_at, id",
            nativeQuery = true)
    List<UnresolvedRow> findUnresolved(long workspaceId, long itemId, Instant cutoff);

    interface UnresolvedRow {
        UUID getId();

        String getName();

        @Nullable
        String getPendingFence();
    }

    /**
     * Pins the version and replaces retained evidence with its completed record. Null and durable removal statements
     * survive even when completion read an earlier record.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "UPDATE item_event SET item_version = :itemVersion, pin_due_at = NULL, "
                    + "evidence = CASE WHEN evidence IS NULL OR evidence -> 'unretained' IS NOT NULL "
                    + "THEN evidence ELSE CAST(:evidence AS jsonb) END "
                    + "WHERE workspace_id = :workspaceId AND id = :id AND item_version IS NULL "
                    + "AND stop_reason IS NULL AND pin_due_at IS NOT NULL AND recorded_at > :deadlineCutoff",
            nativeQuery = true)
    int pin(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("itemVersion") String itemVersion,
            @Param("evidence") @Nullable String evidence,
            @Param("deadlineCutoff") Instant deadlineCutoff);

    /** The retained record of an occasion that waits for its version, as stored. */
    @Query(
            value = "SELECT " + EVIDENCE_COLUMNS
                    + " FROM item_event WHERE workspace_id = :workspaceId AND id = :id AND item_version IS NULL",
            nativeQuery = true)
    Optional<EvidenceRow> findPendingEvidence(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    interface RetentionCandidate {
        long getWorkspaceId();

        UUID getId();

        Instant getRecordedAt();
    }

    @WorkspaceAgnostic(
            "Pages through old events in the order in which they were recorded before each workspace checks its references")
    @Query(value = """
        SELECT workspace_id AS workspaceId, id, recorded_at AS recordedAt FROM item_event
        WHERE recorded_at < :before
          AND (CAST(:afterTime AS timestamptz) IS NULL OR (recorded_at, id) > (:afterTime, :afterId))
        ORDER BY recorded_at, id LIMIT :limit
        """, nativeQuery = true)
    List<RetentionCandidate> expiredPage(
            Instant before, @Nullable Instant afterTime, @Nullable UUID afterId, int limit);

    @Query(value = """
        SELECT id FROM item_event WHERE workspace_id = :workspaceId AND recorded_at < :before
          AND id IN :ids ORDER BY id FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    List<UUID> lockExpired(long workspaceId, Instant before, Set<UUID> ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "DELETE FROM item_event WHERE workspace_id = :workspaceId AND recorded_at < :before AND id IN :ids",
            nativeQuery = true)
    int deleteExpired(long workspaceId, Instant before, List<UUID> ids);

    /** Only the connection that acts for the pull request says what it closes. An edit that arrived late starts nothing. */
    @Query(value = """
        SELECT DISTINCT closer.id FROM item_event e
        JOIN item_relation r ON r.workspace_id=e.workspace_id AND r.to_item_id=e.item_id AND r.type='closes'
        JOIN item_actor actor ON actor.workspace_id=r.workspace_id AND actor.item_id=r.from_item_id
            AND actor.connection_id=r.connection_id AND actor.acting
        JOIN item closer ON closer.workspace_id=r.workspace_id AND closer.id=r.from_item_id
            AND closer.removed_at IS NULL
        JOIN public.scm_work_row w ON w.kind=closer.kind AND w.server_id=closer.server_id
            AND w.native_id=closer.native_number
        WHERE e.workspace_id=:workspaceId AND e.id=:id AND e.stop_reason IS NULL
          AND w.visible AND w.status NOT IN ('closed','merged')
          AND EXISTS (SELECT FROM item_event_change c WHERE c.workspace_id=e.workspace_id AND c.event_id=e.id
              AND c.field IN ('title','description'))
        ORDER BY closer.id
        """, nativeQuery = true)
    List<Long> openWorkClosing(long workspaceId, UUID id);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE item_event SET stop_reason=:reason,pin_due_at=NULL
        WHERE workspace_id=:workspaceId AND id=:id AND item_id=:itemId
          AND stop_reason IS NULL AND item_version IS NULL AND pin_due_at IS NOT NULL
        """, nativeQuery = true)
    int stop(long workspaceId, long itemId, UUID id, String reason);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Work retries only unresolved versions and publishes each request with its workspace.")
    @Query(value = """
        WITH due AS MATERIALIZED (
            SELECT id FROM item_event WHERE pin_due_at <= :now AND recorded_at > :cutoff
            ORDER BY pin_due_at,id FOR UPDATE SKIP LOCKED LIMIT :batch
        ), claimed AS (
            UPDATE item_event e SET pin_due_at=:next FROM due WHERE e.id=due.id
            RETURNING e.workspace_id,e.id,e.item_id
        ) SELECT workspace_id AS "workspaceId",id AS "eventId",item_id AS "itemId" FROM claimed
        """, nativeQuery = true)
    List<PendingPin> requestPins(Instant now, Instant cutoff, Instant next, int batch);

    @Query(
            value =
                    "SELECT id FROM item_event WHERE workspace_id=:workspaceId AND item_id=:itemId AND item_version=:version AND stop_reason IS NULL",
            nativeQuery = true)
    List<UUID> matching(long workspaceId, long itemId, String version);

    @Query(
            value =
                    "SELECT CAST(id AS text) AS id, 'PIN' AS state, pin_due_at AS \"futureDueAt\" FROM item_event WHERE workspace_id=:workspaceId AND pin_due_at IS NOT NULL AND recorded_at > :cutoff",
            nativeQuery = true)
    List<EvaluationWork.Row> pendingPins(long workspaceId, Instant cutoff);

    interface PendingPin {
        long getWorkspaceId();

        long getItemId();

        UUID getEventId();
    }
}
