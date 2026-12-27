package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * The readers of a monitored repository. They are written through the database functions that own its proof, as the
 * repository's other answers are written.
 */
@Repository
public interface ResourceReaderRepository extends JpaRepository<ResourceReader, Long> {

    /**
     * Applies one listing's answer to a monitor of this workspace: {@code LISTED} with every admitted reader, or the
     * reason of a stopped or impossible listing. A complete listing applies only through the workspace's current
     * access and only if no answer applied since the read began.
     *
     * @return whether the answer applied
     */
    @Query(value = """
            SELECT public.store_repository_readers(:workspaceId, CAST(:#{#read.credential()?.connectionId()} AS bigint),
                CAST(:#{#read.credential()?.generation()} AS bigint), CAST(:#{#read.credential()?.lifecycleGeneration()} AS bigint),
                :#{#read.providerId()}, :#{#read.repositoryNativeId()}, :#{#read.syncTargetId()}, :#{#read.generation()},
                CAST(:#{#read.requestedAt()} AS timestamptz), :outcome, CAST(:readers AS bigint[]),
                CAST(:#{#read.credential()?.accessGeneration()} AS bigint))
            """, nativeQuery = true)
    boolean storeReaders(
            @Param("workspaceId") long workspaceId,
            @Param("read") ReadersRead read,
            @Param("outcome") String outcome,
            @Param("readers") Long[] readers);

    /**
     * Drops the person from every monitor of these repositories on the provider and moves each monitor's generation
     * on, so a listing that began before the removal cannot name the person again.
     */
    @WorkspaceAgnostic(
            "The provider removed a person's access to these repositories: a fact about the repositories that"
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

    /**
     * Those of these {@code monitors} whose proven listing names all {@code readerCount} of the {@code readers}. The
     * proof must be within the maximum age, as {@code ResourceReaders#trustedClass} requires. The transaction must have
     * bound the workspace, or row security hides every row.
     */
    @Query(value = """
            SELECT m.id
            FROM repository_to_monitor m
            JOIN repository_proof proof ON proof.monitor_id = m.id
            JOIN resource_reader r ON r.repository_to_monitor_id = m.id AND r.workspace_id = m.workspace_id
            WHERE m.workspace_id = :workspaceId AND m.id IN (:monitors) AND m.unavailable_since IS NULL
              AND proof.visibility_class = 'RESTRICTED' AND proof.proof_state = 'PROVEN'
              AND m.readers_synced_at > statement_timestamp() - make_interval(secs => :maxAgeSeconds)
              AND m.readers_synced_at <= statement_timestamp()
              AND r.provider_id = :providerId AND r.reader_native_id IN (:readers)
            GROUP BY m.id
            HAVING count(*) = :readerCount
            """, nativeQuery = true)
    List<Long> findListingEveryReader(
            @Param("workspaceId") long workspaceId,
            @Param("providerId") long providerId,
            @Param("monitors") Collection<Long> monitors,
            @Param("readers") Collection<Long> readers,
            @Param("readerCount") int readerCount,
            @Param("maxAgeSeconds") double maxAgeSeconds);
}
