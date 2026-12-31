package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The projects that a workspace takes from GitLab. Every read names the workspace. */
public interface ConnectedProjectRepository extends JpaRepository<ConnectedProject, Long> {
    List<ConnectedProject> findAllByWorkspaceId(long workspaceId);

    List<ConnectedProject> findAllByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    Optional<ConnectedProject> findByWorkspaceIdAndId(long workspaceId, long id);

    Optional<ConnectedProject> findByWorkspaceIdAndConnectionIdAndNativeId(
            long workspaceId, long connectionId, long nativeId);

    /** The workspace's row for a stored project, while it names the path at which GitLab last reported the project. */
    @Query("""
            SELECT c.id FROM ConnectedProject c JOIN Project p ON p.providerId = c.providerId AND p.nativeId = c.nativeId
                AND p.pathWithNamespace = c.pathWithNamespace
            WHERE c.workspaceId = :workspaceId AND c.connectionId = :connectionId AND p.id = :projectId
            """)
    Optional<Long> findIdCovering(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("projectId") long projectId);

    boolean existsByWorkspaceIdAndConnectionIdAndNativeId(long workspaceId, long connectionId, long nativeId);
}
