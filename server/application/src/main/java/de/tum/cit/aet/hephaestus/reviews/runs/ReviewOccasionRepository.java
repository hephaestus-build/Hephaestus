package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewOccasion;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ReviewOccasionRepository extends Repository<ReviewOccasion, UUID> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO review_occasion(id,workspace_id,item_id,event_id,name,item_version,recorded_at,state,decided_at,retry_at,waiting_since)
        VALUES (:eventId,:workspaceId,:#{#fact.itemId()},:eventId,:#{#fact.name().value()},:#{#fact.itemVersion()},
                :#{#fact.recordedAt()},'RECORDED',:now,:now,:now)
        ON CONFLICT (id) DO UPDATE SET item_version=excluded.item_version, retry_at=excluded.retry_at,
            waiting_since=:now,claim_id=NULL,claim_until=NULL,source_unavailable=false
        WHERE review_occasion.workspace_id=:workspaceId AND review_occasion.item_id=excluded.item_id
            AND review_occasion.item_version IS NULL AND excluded.item_version IS NOT NULL
            AND review_occasion.state IN ('RECORDED','WAITING')
        """, nativeQuery = true)
    int record(long workspaceId, UUID eventId, ItemEventView fact, Instant now);

    /** A final state also closes an earlier occasion whose publication arrived after the final state. */
    @Query(value = """
        SELECT q.id, q.state FROM review_occasion q
        WHERE q.workspace_id=:workspaceId AND q.item_id=:itemId AND q.state IN ('RECORDED','WAITING')
          AND q.name NOT IN (:terminal) AND EXISTS (
             SELECT 1 FROM review_occasion ending WHERE ending.workspace_id=:workspaceId AND ending.item_id=:itemId
             AND ending.name IN (:terminal) AND ending.recorded_at>=q.recorded_at)
        ORDER BY q.id FOR UPDATE
        """, nativeQuery = true)
    List<ClosedRow> closed(long workspaceId, long itemId, List<String> terminal);

    interface ClosedRow {
        UUID getId();

        String getState();
    }

    /** Those of these events that have no occasion with a version. */
    @Query(value = """
        SELECT e.id FROM unnest(CAST(:ids AS uuid[])) AS e(id) WHERE NOT EXISTS (
            SELECT FROM review_occasion q WHERE q.workspace_id=:workspaceId AND q.id=e.id AND q.item_version IS NOT NULL)
        """, nativeQuery = true)
    List<UUID> unopened(long workspaceId, UUID[] ids);

    @Query(value = """
        SELECT name, item_version AS itemVersion, state, recorded_at AS recordedAt FROM review_occasion
        WHERE workspace_id=:workspaceId AND id=:id AND event_id IS NOT NULL
        """, nativeQuery = true)
    Optional<OccasionRow> find(long workspaceId, UUID id);

    interface OccasionRow {
        String getName();

        @Nullable
        String getItemVersion();

        String getState();

        Instant getRecordedAt();
    }

    @Query(
            value = "SELECT public.settled_review_occasions(:workspaceId,:itemId,CAST(:ids AS uuid[]))",
            nativeQuery = true)
    long settled(long workspaceId, long itemId, UUID[] ids);

    @WorkspaceAgnostic("The migration lock applies to every workspace and reads no table.")
    @Query(value = "SELECT " + MaintenanceBarrier.LIFTED, nativeQuery = true)
    boolean maintenanceBarrierLifted();

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review_occasion SET claim_id=:claim, claim_until=CAST(:now AS timestamptz) + interval '10 minutes', last_attempted_at=:now,
            waiting_since=coalesce(waiting_since,retry_at)
        WHERE workspace_id=:workspaceId AND item_id=:itemId AND id=:id AND retry_at<=:now
            AND (claim_until IS NULL OR claim_until<=:now)
            AND (waiting_since IS NOT NULL OR (:enabled AND item_version IS NOT NULL))
            AND\s""" + MaintenanceBarrier.LIFTED, nativeQuery = true)
    int claim(long workspaceId, long itemId, UUID id, UUID claim, Instant now, boolean enabled);

    @Query(value = """
        SELECT id FROM review_occasion
        WHERE workspace_id=:workspaceId AND item_id=:itemId AND id=:id AND claim_id=:claim AND claim_until>:now
        FOR UPDATE
        """, nativeQuery = true)
    Optional<UUID> lockClaim(long workspaceId, long itemId, UUID id, UUID claim, Instant now);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review_occasion SET claim_id=NULL,claim_until=NULL,waiting_since=NULL,source_unavailable=false,
            retry_at=CASE WHEN state IN ('RECORDED','WAITING') AND item_version IS NOT NULL THEN CAST(:retryAt AS timestamptz) END
        WHERE workspace_id=:workspaceId AND id=:id AND claim_id=:claim
        """, nativeQuery = true)
    void release(long workspaceId, UUID id, UUID claim, Instant retryAt);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review_occasion SET source_unavailable=:capture,retry_at=:retryAt,claim_id=NULL,claim_until=NULL
        WHERE workspace_id=:workspaceId AND id=:id AND claim_id=:claim AND claim_until>:now
        """, nativeQuery = true)
    int failed(long workspaceId, UUID id, UUID claim, Instant now, Instant retryAt, boolean capture);

    @Query(value = """
        SELECT EXISTS(SELECT FROM review WHERE workspace_id=:workspaceId AND item_id=:itemId
            AND item_version=:version AND kind='ITEM')
        """, nativeQuery = true)
    boolean reviewed(long workspaceId, long itemId, String version);

    @WorkspaceAgnostic("The monitor reads the time of the oldest unfinished wake across all workspaces.")
    @Query(value = "SELECT public.oldest_review_wake()", nativeQuery = true)
    Optional<Instant> oldestWake();

    @WorkspaceAgnostic("The owner function returns only due keys. Each transaction binds the stored workspace.")
    @Query(value = """
        SELECT event_id AS id,workspace_id AS "workspaceId",item_id AS "itemId"
        FROM public.due_review_occasions(:now,:expired,:retired,:enabled,:batch,:skipped)
        """, nativeQuery = true)
    List<DueEvent> claimDue(Instant now, Instant expired, Instant retired, boolean enabled, int batch, int skipped);

    @WorkspaceAgnostic("The owner function answers for event keys that Work named. It returns no fact of the work.")
    @Query(value = """
        SELECT event_id AS id,pinned,pending FROM public.recorded_review_occasions(CAST(:ids AS uuid[]))
        """, nativeQuery = true)
    List<Stored> stored(UUID[] ids);

    interface Stored {
        UUID getId();

        boolean getPinned();

        boolean getPending();
    }

    @Query(value = """
        SELECT DISTINCT item_id FROM review_occasion
        WHERE workspace_id=:workspaceId AND item_id=ANY(CAST(:itemIds AS bigint[])) AND state='STARTED'
        """, nativeQuery = true)
    Set<Long> startedItems(long workspaceId, Long[] itemIds);

    interface DueEvent {
        UUID getId();

        long getWorkspaceId();

        long getItemId();
    }

    @Query(value = """
        SELECT q.state,q.reason,q.recorded_at AS "recordedAt",q.retry_at AS "retryAt"
        FROM review_occasion q WHERE q.workspace_id=:workspaceId AND q.item_id=:itemId AND q.id=:id FOR UPDATE
        """, nativeQuery = true)
    Optional<DueRow> lockDue(long workspaceId, long itemId, UUID id);

    interface DueRow {
        String getState();

        @Nullable
        String getReason();

        @Nullable
        Instant getRecordedAt();

        @Nullable
        Instant getRetryAt();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM review_occasion q WHERE q.workspace_id=:workspaceId AND q.id=:id
          AND q.decided_at < :before AND q.state IN ('STARTED','WITHHELD','EXPIRED') AND q.retry_at IS NULL
          AND NOT EXISTS (SELECT FROM review r WHERE r.workspace_id=q.workspace_id AND r.event_id=q.id)
        """, nativeQuery = true)
    void retire(long workspaceId, UUID id, Instant before);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review_occasion SET retry_at=:retryAt WHERE workspace_id=:workspaceId AND item_id=:itemId AND id IN (:ids)
        AND state='WAITING' AND reason IN ('QUIET_WINDOW','REVIEW_IN_PROGRESS') AND (retry_at IS NULL OR retry_at<=:dueBy)
        """, nativeQuery = true)
    void postponeHeld(long workspaceId, long itemId, Collection<UUID> ids, Instant dueBy, Instant retryAt);

    /** One snapshot reads the queues of all workspaces, and a transaction can bind only one of them. */
    @Query(value = """
        SELECT CAST(id AS text) AS id, state, due_at AS "futureDueAt"
        FROM public.unfinished_review_occasions(CAST(:workspaceIds AS bigint[]), make_interval(secs => :lapseSeconds), :enabled)
        """, nativeQuery = true)
    List<EvaluationWork.Row> findEvaluationWork(Long[] workspaceIds, long lapseSeconds, boolean enabled);

    @Query(
            value =
                    "SELECT id, name, item_version AS itemVersion, state, reason, recorded_at AS recordedAt, decided_at AS decidedAt "
                            + "FROM review_occasion WHERE workspace_id = :workspaceId AND item_id = :itemId AND item_version IS NOT NULL "
                            + "AND state IN ('RECORDED','WAITING') ORDER BY recorded_at, id",
            nativeQuery = true)
    List<OpenRow> findOpen(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** Locks the selected occasions in one order before a review settles its window. */
    @Query(value = """
        SELECT id, name, item_version AS itemVersion, state, reason, recorded_at AS recordedAt, decided_at AS decidedAt
        FROM review_occasion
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

        Instant getRecordedAt();

        Instant getDecidedAt();
    }

    /**
     * Holds open occasions of the item in its window, waiting for {@code reason} until {@code until}. An occasion that
     * already waits in the window keeps the moment it joined, so the cap counts from the window's first occasion.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value =
                    "UPDATE review_occasion SET decided_at = CASE WHEN state = 'WAITING' AND reason IN ('QUIET_WINDOW','REVIEW_IN_PROGRESS') "
                            + "THEN decided_at ELSE :now END, "
                            + "state = 'WAITING', reason = :reason, retry_at = :until, claim_id=NULL, claim_until=NULL, waiting_since=NULL, source_unavailable=false "
                            + "WHERE workspace_id = :workspaceId AND item_id = :itemId AND id IN (:ids) AND state IN ('RECORDED','WAITING')",
            nativeQuery = true)
    int hold(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("ids") Collection<UUID> ids,
            @Param("reason") String reason,
            @Param("now") Instant now,
            @Param("until") Instant until);

    record Decision(
            ItemEventState from,
            ItemEventState to,
            @Nullable ReviewRequestReason reason,
            Instant at,
            @Nullable Instant retryAt) {}

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE review_occasion SET state=:#{#decision.to().name()}, reason=:#{#decision.reason()?.name()},
            decided_at=:#{#decision.at()}, claim_id=NULL,claim_until=NULL,
            retry_at=CASE WHEN waiting_since IS NOT NULL AND claim_id IS NULL AND :#{#decision.to().name()} IN ('EXPIRED','WITHHELD')
                          THEN retry_at ELSE :#{#decision.retryAt()} END,
            waiting_since=CASE WHEN claim_id IS NULL AND :#{#decision.to().name()} IN ('EXPIRED','WITHHELD')
                               THEN waiting_since END, source_unavailable=false
        WHERE workspace_id=:workspaceId AND id=:id AND state=:#{#decision.from().name()}
        """, nativeQuery = true)
    int decide(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("decision") Decision decision);
}
