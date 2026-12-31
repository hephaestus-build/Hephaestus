package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RepositoryObservationQueries extends org.springframework.data.repository.Repository<Repository, Long> {

    record Snapshot(long monitorId, long nativeId, long proofGeneration) {}

    @Query(value = "SELECT statement_timestamp()", nativeQuery = true)
    Instant databaseTime();

    @Query(value = """
        SELECT id, native_id, proof_generation FROM repository_to_monitor
        WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND provider_id = :providerId
            AND (CAST(:monitor AS bigint) IS NULL OR id = :monitor)
        """, nativeQuery = true)
    List<Snapshot> capture(long workspaceId, long connectionId, long providerId, @Nullable Long monitor);

    record Access(boolean currentAccess, @Nullable Instant changedAt, boolean publicProvesAccess) {}

    @Query(value = """
            SELECT public.store_repository_observation(
                :#{#read.scopeId()}, CAST(:#{#read.credential()?.connectionId()} AS bigint),
                :#{#read.providerId()}, :#{#read.repositoryNativeId()}, CAST(:#{#read.syncTargetId()} AS bigint),
                :#{#read.generation()}, CAST(:#{#read.requestedAt()} AS timestamptz), :observation, CAST(:visibility AS text),
                CAST(:patch AS jsonb), :#{#access.currentAccess()}, CAST(:#{#access.changedAt()} AS timestamptz), :#{#access.publicProvesAccess()})
            """, nativeQuery = true)
    long applyObservation(
            @Param("read") ReadersRead read,
            @Param("observation") String observation,
            @Param("visibility") @Nullable String visibility,
            @Param("patch") @Nullable String patch,
            @Param("access") Access access);

    @WorkspaceAgnostic("A provider deletion names the shared repository by server and native ID")
    @Query(value = """
        SELECT id FROM repository
        WHERE provider_id = :providerId AND native_id = :nativeId AND :receivedAt <= statement_timestamp()
          AND (metadata_observed_at IS NULL OR metadata_observed_at < :receivedAt)
        FOR UPDATE
        """, nativeQuery = true)
    Optional<Long> lockForDeletion(long providerId, long nativeId, Instant receivedAt);

    @WorkspaceAgnostic("Project sync stores who may open the work of one shared mirror row")
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE public.repository SET issues_access = CAST(:issues AS text),
                merge_requests_access = CAST(:mergeRequests AS text),
                repository_access = CAST(:files AS text), feature_access_read_at = :readAt
            WHERE id = :repositoryId AND (feature_access_read_at IS NULL OR feature_access_read_at <= :readAt)
            """, nativeQuery = true)
    int storeFeatureAccess(
            @Param("repositoryId") long repositoryId,
            @Param("issues") @Nullable String issues,
            @Param("mergeRequests") @Nullable String mergeRequests,
            @Param("files") @Nullable String files,
            @Param("readAt") Instant readAt);

    @Query("SELECT r.nativeId FROM Repository r WHERE r.id = :repositoryId")
    Optional<Long> nativeIdOf(@Param("repositoryId") long repositoryId);

    // The mirror trigger invalidates the matching public proofs in the same transaction.
    @WorkspaceAgnostic(
            "A verified provider-wide loss narrows one shared mirror identified by provider and repository id")
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE public.repository AS r
            SET visibility = CASE WHEN r.visibility = 'PUBLIC' THEN 'UNKNOWN' ELSE r.visibility END,
                metadata_observed_at = clock_timestamp()
            WHERE r.id = :repositoryId AND r.provider_id = :providerId
              AND (r.metadata_observed_at IS NULL OR r.metadata_observed_at < :checkedAt)
            """, nativeQuery = true)
    int restrictPublicAccess(
            @Param("providerId") long providerId,
            @Param("repositoryId") long repositoryId,
            @Param("checkedAt") Instant checkedAt);

    @WorkspaceAgnostic("Collaborator sync stamps the shared mirror row whose collaborators it has just replaced")
    @Modifying
    @Query(
            "UPDATE Repository r SET r.readersListedAt = :listedFrom, r.readersGeneration = r.readersGeneration + 1 WHERE r.id = :repositoryId AND r.readersGeneration = :generation")
    int markReadersListed(
            @Param("repositoryId") long repositoryId,
            @Param("listedFrom") Instant listedFrom,
            @Param("generation") long generation);

    @WorkspaceAgnostic("A provider access change invalidates listings of the affected shared repositories")
    @Modifying
    @Query("""
            UPDATE Repository r SET r.readersGeneration = r.readersGeneration + 1,
                r.readersListedAt = CASE WHEN :clearProof = true THEN NULL ELSE r.readersListedAt END
            WHERE r.providerId = :providerId AND r.nativeId IN :nativeIds
            """)
    void invalidateReaderListings(
            @Param("providerId") long providerId,
            @Param("nativeIds") List<Long> nativeIds,
            @Param("clearProof") boolean clearProof);

    @WorkspaceAgnostic("Collaborator sync clears the proof on the shared mirror row it could not list completely")
    @Modifying
    @Query(
            "UPDATE Repository r SET r.readersListedAt = NULL, r.readersGeneration = r.readersGeneration + 1 WHERE r.id = :repositoryId")
    void clearReadersListed(@Param("repositoryId") long repositoryId);
}
