package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface SessionMomentRepository extends Repository<AgreedMoment, UUID> {
    @Transactional
    AgreedMoment save(AgreedMoment moment);

    @Query("""
        SELECT m.id FROM AgreedMoment m WHERE m.workspaceId=:workspaceId AND m.connectionId=:connection
        AND m.itemId=:item AND m.workflowId IS NULL AND m.selector=:event AND m.runId IS NULL AND m.reachedBy IS NULL
        """)
    List<UUID> matching(long workspaceId, long connection, long item, String event);

    @WorkspaceAgnostic("Each session wakes in the workspace that stored the agreement")
    @NativeQuery("SELECT w FROM public.workspaces_with_session_moments(:now) w ORDER BY w")
    List<Long> workspaces(Instant now);

    @Query("""
        SELECT m.id FROM AgreedMoment m WHERE m.workspaceId=:workspaceId AND m.itemId IS NOT NULL AND m.workflowId IS NULL
        AND m.runId IS NULL AND m.dueAt<=:now AND m.reachedBy IS NULL ORDER BY m.dueAt,m.id
        """)
    List<UUID> due(long workspaceId, Instant now);

    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT m FROM AgreedMoment m WHERE m.workspaceId=:workspaceId AND m.id=:id
        AND m.itemId IS NOT NULL AND m.workflowId IS NULL AND m.runId IS NULL AND m.reachedBy IS NULL
        """)
    Optional<AgreedMoment> lock(long workspaceId, UUID id);

    String OWNED =
            "m.workspaceId=:workspaceId AND m.destination='session' AND m.runId IS NULL AND m.itemId IS NULL AND m.workflowId IS NULL";

    @Query("SELECT m FROM AgreedMoment m WHERE " + OWNED + " AND m.id=:id")
    Optional<AgreedMoment> deadline(long workspaceId, UUID id);

    @Query("SELECT m FROM AgreedMoment m WHERE " + OWNED + " AND m.dueAt<=:now")
    List<AgreedMoment> elapsed(long workspaceId, Instant now);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM AgreedMoment m WHERE " + OWNED + " AND m.id=:id AND m.dueAt<=coalesce(:dueBy,m.dueAt)")
    int cancel(long workspaceId, UUID id, @Nullable Instant dueBy);
}
