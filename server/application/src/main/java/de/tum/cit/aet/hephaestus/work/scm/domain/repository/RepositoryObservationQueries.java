package de.tum.cit.aet.hephaestus.work.scm.domain.repository;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.ReadersRead;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RepositoryObservationQueries extends org.springframework.data.repository.Repository<Repository, Long> {

    interface Snapshot {
        @Nullable
        Long getConnectionId();

        long getCredentialsGeneration();

        long getLifecycleGeneration();

        @Nullable
        Long getMonitorId();

        @Nullable
        Long getNativeId();

        long getProofGeneration();

        Instant getObservedAt();
    }

    @Query(value = "SELECT statement_timestamp()", nativeQuery = true)
    Instant databaseTime();

    @Query(value = """
            SELECT s.connection_id AS "connectionId", s.credentials_generation AS "credentialsGeneration",
                s.lifecycle_generation AS "lifecycleGeneration", s.monitor_id AS "monitorId",
                s.native_id AS "nativeId", s.proof_generation AS "proofGeneration", s.observed_at AS "observedAt"
            FROM public.capture_repository_observations(:workspaceId, :providerId, CAST(:monitor AS bigint)) AS s
            """, nativeQuery = true)
    List<Snapshot> capture(
            @Param("workspaceId") long workspace,
            @Param("providerId") long provider,
            @Param("monitor") @Nullable Long monitor);

    @Query(value = """
            SELECT public.store_repository_observation(
                :#{#read.scopeId()}, CAST(:#{#read.credential()?.connectionId()} AS bigint),
                CAST(:#{#read.credential()?.generation()} AS bigint),
                CAST(:#{#read.credential()?.lifecycleGeneration()} AS bigint),
                :#{#read.providerId()}, :#{#read.repositoryNativeId()}, CAST(:#{#read.syncTargetId()} AS bigint),
                :#{#read.generation()}, CAST(:#{#read.requestedAt()} AS timestamptz), :observation, CAST(:visibility AS text),
                CAST(:patch AS jsonb))
            """, nativeQuery = true)
    long applyObservation(
            @Param("read") ReadersRead read,
            @Param("observation") String observation,
            @Param("visibility") @Nullable String visibility,
            @Param("patch") @Nullable String patch);

    @WorkspaceAgnostic("One provider-wide observation can end the public access of several workspaces")
    @Query(value = """
            SELECT DISTINCT m.workspace_id FROM public.repository_to_monitor AS m
            WHERE m.native_id = :nativeId AND m.public_observation_at IS NOT NULL
            ORDER BY m.workspace_id
            """, nativeQuery = true)
    List<Long> workspacesConfirmedPublic(@Param("nativeId") long nativeId);

    @Query(value = "SELECT r.native_id FROM public.repository AS r WHERE r.id = :repositoryId", nativeQuery = true)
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
