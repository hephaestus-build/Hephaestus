package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Writes the readers of a monitored repository through the database functions that own its proof, as the repository's
 * other answers are written.
 */
@Repository
public interface ResourceReaderRepository extends JpaRepository<ResourceReader, Long> {

    /**
     * Applies one listing's answer to a monitor of this workspace: {@code LISTED} with every admitted reader, or the
     * reason of a stopped or impossible listing. A complete listing applies only through the workspace's current
     * credential and only if no answer applied since the read began.
     *
     * @return whether the answer applied
     */
    @Query(value = """
            SELECT public.store_repository_readers(:workspaceId, CAST(:connectionId AS bigint),
                CAST(:credentialGeneration AS bigint), CAST(:lifecycleGeneration AS bigint), :providerId,
                :repositoryNativeId, :monitorId, :generation, CAST(:requestedAt AS timestamptz), :outcome,
                CAST(:readers AS bigint[]))
            """, nativeQuery = true)
    boolean storeReaders(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") @Nullable Long connectionId,
            @Param("credentialGeneration") @Nullable Long credentialGeneration,
            @Param("lifecycleGeneration") @Nullable Long lifecycleGeneration,
            @Param("providerId") long providerId,
            @Param("repositoryNativeId") long repositoryNativeId,
            @Param("monitorId") long monitorId,
            @Param("generation") long generation,
            @Param("requestedAt") Instant requestedAt,
            @Param("outcome") String outcome,
            @Param("readers") Long[] readers);

    /**
     * Drops the person from every monitor of these repositories on the provider and moves each monitor's generation
     * on, so a listing that began before the removal cannot name the person again.
     */
    @WorkspaceAgnostic("The provider removed a person's access to these repositories: a fact about the repositories that"
            + " ends that person's reader rows in every workspace that monitors them")
    @Query(
            value = "SELECT public.forget_repository_reader(:providerId, CAST(:repositories AS bigint[]),"
                    + " :readerNativeId)",
            nativeQuery = true)
    int forgetReader(
            @Param("providerId") long providerId,
            @Param("repositories") Long[] repositoryNativeIds,
            @Param("readerNativeId") long readerNativeId);

    /** Ends every monitor's listing of the repository on the provider, such as after a team lost its access. */
    @WorkspaceAgnostic("The provider removed access to one repository that the mirror cannot attribute: it ends the"
            + " listing of every workspace that monitors it")
    @Query(value = "SELECT public.end_repository_listings(:providerId, :repositoryNativeId)", nativeQuery = true)
    int endListings(@Param("providerId") long providerId, @Param("repositoryNativeId") long repositoryNativeId);
}
