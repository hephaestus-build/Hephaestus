package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewOccasion;
import de.tum.cit.aet.hephaestus.work.api.ItemEventView;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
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
import org.springframework.transaction.annotation.Transactional;

public interface ReviewOccasionRepository extends Repository<ReviewOccasion, UUID> {
    @Modifying
    @Query(value = """
        INSERT INTO review_occasion(id,workspace_id,item_id,event_id,name,item_version,occurred_at,state,decided_at,retry_at)
        VALUES (:eventId,:workspaceId,:#{#fact.itemId()},:eventId,:#{#fact.name().value()},:#{#fact.itemVersion()},
                :#{#fact.occurredAt()},'RECORDED',:now,CAST(:retryAt AS timestamptz))
        ON CONFLICT (id) DO UPDATE SET item_version=excluded.item_version, retry_at=excluded.retry_at
        WHERE review_occasion.workspace_id=:workspaceId AND review_occasion.item_id=excluded.item_id
            AND ((review_occasion.item_version IS NULL AND excluded.item_version IS NOT NULL)
                OR (review_occasion.state='RECORDED' AND review_occasion.retry_at IS NULL AND review_occasion.wake_id IS NULL))
            AND review_occasion.state IN ('RECORDED','WAITING')
        """, nativeQuery = true)
    int record(long workspaceId, UUID eventId, ItemEventView fact, Instant now, @Nullable Instant retryAt);

    /** Those of these events that have no occasion with a version. */
    @Query(value = """
        SELECT e.id FROM unnest(CAST(:ids AS uuid[])) AS e(id) WHERE NOT EXISTS (
            SELECT FROM review_occasion q WHERE q.workspace_id=:workspaceId AND q.id=e.id AND q.item_version IS NOT NULL)
        """, nativeQuery = true)
    List<UUID> unopened(long workspaceId, UUID[] ids);

    @Query(value = """
        SELECT name, item_version AS itemVersion, state, occurred_at AS occurredAt FROM review_occasion
        WHERE workspace_id=:workspaceId AND id=:id AND event_id IS NOT NULL
        """, nativeQuery = true)
    Optional<OccasionRow> find(long workspaceId, UUID id);

    interface OccasionRow {
        String getName();

        @Nullable
        String getItemVersion();

        String getState();

        Instant getOccurredAt();
    }

    @Query(
            value = "SELECT public.settled_review_occasions(:workspaceId,:itemId,CAST(:ids AS uuid[]))",
            nativeQuery = true)
    long settled(long workspaceId, long itemId, UUID[] ids);

    @Modifying
    @Query(value = """
        UPDATE review_occasion SET wake_id=:wake, wake_at=coalesce(wake_at,:now),wake_offered_at=:now, wake_attempted_at=NULL,wake_retry_at=NULL, source_unavailable=false
        WHERE workspace_id=:workspaceId AND item_id=:itemId AND id=:eventId AND event_id IS NOT NULL
        """, nativeQuery = true)
    int offer(long workspaceId, long itemId, UUID eventId, UUID wake, Instant now);

    @Modifying
    @Query(value = """
        INSERT INTO review_occasion(id,workspace_id,item_id,state,decided_at,wake_id,wake_at)
        VALUES (:wake,:workspaceId,:itemId,'OBSERVED',:now,:wake,:now)
        ON CONFLICT (workspace_id,item_id) WHERE event_id IS NULL
        DO UPDATE SET wake_id=excluded.wake_id, wake_offered_at=:now, wake_attempted_at=NULL,wake_retry_at=NULL, source_unavailable=false
        """, nativeQuery = true)
    int observe(long workspaceId, long itemId, UUID wake, Instant now);

    @Modifying
    @Query(value = """
        UPDATE review_occasion SET wake_id=NULL,wake_at=NULL,wake_offered_at=NULL,wake_attempted_at=NULL,wake_retry_at=NULL, source_unavailable=false
        WHERE workspace_id=:workspaceId AND id=:eventId AND wake_id=:wake
        """, nativeQuery = true)
    void complete(long workspaceId, UUID eventId, UUID wake);

    @Modifying
    @Query(value = """
        DELETE FROM review_occasion WHERE workspace_id=:workspaceId AND item_id=:itemId
        AND event_id IS NULL AND wake_id=:wake
        """, nativeQuery = true)
    void observed(long workspaceId, long itemId, UUID wake);

    @Modifying
    @Query(value = """
        UPDATE review_occasion SET wake_attempted_at=:now,wake_retry_at=NULL
        WHERE workspace_id=:workspaceId AND item_id=:itemId AND wake_id=:wake AND wake_attempted_at IS NULL
        """, nativeQuery = true)
    int attemptWake(long workspaceId, long itemId, UUID wake, Instant now);

    @Modifying
    @Query(value = """
        UPDATE review_occasion SET source_unavailable=:capture,wake_retry_at=:retryAt
        WHERE workspace_id=:workspaceId AND item_id=:itemId AND wake_id=:wake
        """, nativeQuery = true)
    int failed(long workspaceId, long itemId, UUID wake, Instant retryAt, boolean capture);

    @WorkspaceAgnostic("The monitor reads the time of the oldest unfinished wake across all workspaces.")
    @Query(value = "SELECT public.oldest_review_wake()", nativeQuery = true)
    Optional<Instant> oldestWake();

    @Transactional
    @WorkspaceAgnostic("The owner function claims pending keys. A worker binds the stored workspace.")
    @Query(value = "SELECT * FROM public.due_review_wakes(:due,:batch)", nativeQuery = true)
    List<ReviewWakeEvent> due(Instant due, int batch);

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
        SELECT q.state,q.reason,q.occurred_at AS "occurredAt", q.retry_at AS "retryAt",
            (q.wake_id IS NOT NULL OR q.item_version IS NULL) AS busy
        FROM review_occasion q
        WHERE q.workspace_id=:workspaceId AND q.item_id=:itemId AND q.event_id=:id AND q.id=:id FOR UPDATE OF q
        """, nativeQuery = true)
    Optional<DueRow> lockDue(long workspaceId, long itemId, UUID id);

    interface DueRow {
        String getState();

        @Nullable
        String getReason();

        Instant getOccurredAt();

        @Nullable
        Instant getRetryAt();

        boolean getBusy();
    }

    @Modifying
    @Query(value = """
        DELETE FROM review_occasion q WHERE q.workspace_id=:workspaceId AND q.id=:id
          AND q.decided_at < :before AND q.state IN ('STARTED','WITHHELD','EXPIRED') AND q.wake_id IS NULL
          AND NOT EXISTS (SELECT FROM review r WHERE r.workspace_id=q.workspace_id AND r.event_id=q.id)
        """, nativeQuery = true)
    void retire(long workspaceId, UUID id, Instant before);

    @Modifying
    @Query(value = """
        UPDATE review_occasion SET retry_at=:retryAt WHERE workspace_id=:workspaceId AND item_id=:itemId AND id IN (:ids)
        AND state='WAITING' AND reason IN ('QUIET_WINDOW','REVIEW_IN_PROGRESS') AND (retry_at IS NULL OR retry_at<=:dueBy)
        """, nativeQuery = true)
    void postponeHeld(long workspaceId, long itemId, Collection<UUID> ids, Instant dueBy, Instant retryAt);

    @Modifying
    @Query(value = """
        UPDATE review_occasion SET last_attempted_at=:now,retry_at=:retryAt
        WHERE workspace_id=:workspaceId AND id=:id AND state IN ('RECORDED','WAITING')
        """, nativeQuery = true)
    int attempted(long workspaceId, UUID id, Instant now, Instant retryAt);

    /** One snapshot reads the queues of all workspaces, and a transaction can bind only one of them. */
    @Query(value = """
        SELECT CAST(id AS text) AS id, state, due_at AS "futureDueAt"
        FROM public.unfinished_review_occasions(CAST(:workspaceIds AS bigint[]), make_interval(secs => :lapseSeconds), :enabled)
        """, nativeQuery = true)
    List<EvaluationWork.Row> findEvaluationWork(Long[] workspaceIds, long lapseSeconds, boolean enabled);

    @Query(
            value =
                    "SELECT id, name, item_version AS itemVersion, state, reason, occurred_at AS occurredAt, decided_at AS decidedAt "
                            + "FROM review_occasion WHERE workspace_id = :workspaceId AND item_id = :itemId AND item_version IS NOT NULL "
                            + "AND state IN ('RECORDED','WAITING') ORDER BY occurred_at, id",
            nativeQuery = true)
    List<OpenRow> findOpen(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** Locks the selected occasions in one order before a review settles its window. */
    @Query(value = """
        SELECT id, name, item_version AS itemVersion, state, reason, occurred_at AS occurredAt, decided_at AS decidedAt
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
                    "UPDATE review_occasion SET decided_at = CASE WHEN state = 'WAITING' AND reason IN ('QUIET_WINDOW','REVIEW_IN_PROGRESS') "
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

    record Decision(
            ItemEventState from,
            ItemEventState to,
            @Nullable ReviewRequestReason reason,
            Instant at,
            @Nullable Instant retryAt) {}

    @Modifying
    @Query(value = """
        UPDATE review_occasion SET state=:#{#decision.to().name()}, reason=:#{#decision.reason()?.name()},
            decided_at=:#{#decision.at()}, retry_at=:#{#decision.retryAt()}
        WHERE workspace_id=:workspaceId AND id=:id AND state=:#{#decision.from().name()}
        """, nativeQuery = true)
    int decide(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("decision") Decision decision);
}
