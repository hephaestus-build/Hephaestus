package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The projects of one GitLab server. {@link ProjectObservationStore} writes them. A caller proves its connection first. */
@WorkspaceAgnostic("Projects are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface ProjectRepository extends JpaRepository<Project, Long> {
    /** What the adapter checks before a workspace connects a project. */
    record Candidate(long id, long nativeId, long serverId, String path) {}

    /** Reads the present identities of the projects under the lock of the connection. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository$Candidate(
                p.id, p.nativeId, p.serverId, p.pathWithNamespace)
            FROM Project p WHERE p.id IN :ids
            """)
    List<Candidate> findCandidates(@Param("ids") Collection<Long> ids);

    Optional<Project> findByServerIdAndNativeId(long serverId, long nativeId);

    List<Project> findAllByServerIdAndNativeIdIn(long serverId, Collection<Long> nativeIds);

    Optional<Project> findByServerIdAndPathWithNamespace(long serverId, String pathWithNamespace);

    Optional<Project> findByServerIdAndPathWithNamespaceIgnoreCase(long serverId, String pathWithNamespace);

    /** The shared lock of a new item for the project; it fails at once when a deletion holds the row. */
    @Query(value = "SELECT p.id FROM gitlab.project p WHERE p.id = :id FOR KEY SHARE NOWAIT", nativeQuery = true)
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<Long> acquireIndexClaim(@Param("id") long id);

    /** The lock of a deletion; it fails at once when another transaction uses the row. */
    @Query(value = "SELECT p.id FROM gitlab.project p WHERE p.id = :id FOR UPDATE NOWAIT", nativeQuery = true)
    Optional<Long> claimForDeletion(@Param("id") long id);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM gitlab.project WHERE id = :id", nativeQuery = true)
    void deleteClaimed(@Param("id") long id);

    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Transactional
    @Modifying
    @Query("UPDATE Project p SET p.lastSyncAt = :lastSyncAt WHERE p.id = :id")
    void updateLastSyncAt(@Param("id") long id, @Param("lastSyncAt") Instant lastSyncAt);
}
