package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ProjectObservationQueries extends Repository<Project, Long> {

    record Snapshot(long monitorId, long nativeId, long proofGeneration) {}

    @Query(value = "SELECT statement_timestamp()", nativeQuery = true)
    Instant databaseTime();

    @Query(value = """
        SELECT id, native_id, proof_generation FROM gitlab.connected_project
        WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND server_id = :serverId
            AND (CAST(:monitor AS bigint) IS NULL OR id = :monitor)
        """, nativeQuery = true)
    List<Snapshot> capture(long workspaceId, long connectionId, long serverId, @Nullable Long monitor);

    record Access(boolean currentAccess, @Nullable Instant changedAt, boolean publicProvesAccess) {}

    @Query(value = """
            SELECT gitlab.store_project_observation(
                :#{#read.scopeId()}, CAST(:#{#read.credential()?.connectionId()} AS bigint),
                :#{#read.serverId()}, :#{#read.repositoryNativeId()}, CAST(:#{#read.syncTargetId()} AS bigint),
                :#{#read.generation()}, CAST(:#{#read.requestedAt()} AS timestamptz), :observation, CAST(:visibility AS text),
                CAST(:patch AS jsonb), :#{#access.currentAccess()}, CAST(:#{#access.changedAt()} AS timestamptz), :#{#access.publicProvesAccess()})
            """, nativeQuery = true)
    long applyObservation(
            @Param("read") ReadersRead read,
            @Param("observation") String observation,
            @Param("visibility") @Nullable String visibility,
            @Param("patch") @Nullable String patch,
            @Param("access") Access access);

    @WorkspaceAgnostic("A provider deletion names the project by server and native ID")
    @Query(value = """
        SELECT id FROM gitlab.project
        WHERE server_id = :serverId AND native_id = :nativeId AND :receivedAt <= statement_timestamp()
          AND (metadata_observed_at IS NULL OR metadata_observed_at < :receivedAt)
        FOR UPDATE
        """, nativeQuery = true)
    Optional<Long> lockForDeletion(long serverId, long nativeId, Instant receivedAt);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Project sync stores who may open the work of one project")
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE gitlab.project SET issues_access = CAST(:issues AS text),
                merge_requests_access = CAST(:mergeRequests AS text),
                repository_access = CAST(:files AS text), feature_access_read_at = :readAt
            WHERE id = :projectId AND (feature_access_read_at IS NULL OR feature_access_read_at <= :readAt)
            """, nativeQuery = true)
    int storeFeatureAccess(
            @Param("projectId") long projectId,
            @Param("issues") @Nullable String issues,
            @Param("mergeRequests") @Nullable String mergeRequests,
            @Param("files") @Nullable String files,
            @Param("readAt") Instant readAt);

    @Query("SELECT r.nativeId FROM Project r WHERE r.id = :projectId")
    Optional<Long> nativeIdOf(@Param("projectId") long projectId);

    // The mirror trigger invalidates the matching public proofs in the same transaction.
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A verified provider-wide loss narrows one project identified by provider and project id")
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE gitlab.project AS r
            SET visibility = CASE WHEN r.visibility = 'PUBLIC' THEN 'UNKNOWN' ELSE r.visibility END,
                metadata_observed_at = clock_timestamp()
            WHERE r.id = :projectId AND r.server_id = :serverId
              AND (r.metadata_observed_at IS NULL OR r.metadata_observed_at < :checkedAt)
            """, nativeQuery = true)
    int restrictPublicAccess(
            @Param("serverId") long serverId,
            @Param("projectId") long projectId,
            @Param("checkedAt") Instant checkedAt);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Member sync stamps the project whose members it has just replaced")
    @Modifying
    @Query(
            "UPDATE Project r SET r.readersListedAt = :listedFrom, r.readersGeneration = r.readersGeneration + 1 WHERE r.id = :projectId AND r.readersGeneration = :generation")
    int markReadersListed(
            @Param("projectId") long projectId,
            @Param("listedFrom") Instant listedFrom,
            @Param("generation") long generation);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A provider access change invalidates listings of the affected projects")
    @Modifying
    @Query("""
            UPDATE Project r SET r.readersGeneration = r.readersGeneration + 1,
                r.readersListedAt = CASE WHEN :clearProof = true THEN NULL ELSE r.readersListedAt END
            WHERE r.serverId = :serverId AND r.nativeId IN :nativeIds
            """)
    void invalidateReaderListings(
            @Param("serverId") long serverId,
            @Param("nativeIds") List<Long> nativeIds,
            @Param("clearProof") boolean clearProof);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Member sync clears the proof on the project it could not list completely")
    @Modifying
    @Query(
            "UPDATE Project r SET r.readersListedAt = NULL, r.readersGeneration = r.readersGeneration + 1 WHERE r.id = :projectId")
    void clearReadersListed(@Param("projectId") long projectId);
}
