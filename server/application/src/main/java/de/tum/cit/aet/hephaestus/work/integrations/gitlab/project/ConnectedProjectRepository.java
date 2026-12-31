package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** The projects that a workspace takes from GitLab. Every read names the workspace. */
public interface ConnectedProjectRepository extends JpaRepository<ConnectedProject, Long> {
    List<ConnectedProject> findAllByWorkspaceId(long workspaceId);

    List<ConnectedProject> findAllByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    Optional<ConnectedProject> findByWorkspaceIdAndId(long workspaceId, long id);

    Optional<ConnectedProject> findByWorkspaceIdAndConnectionIdAndNativeId(
            long workspaceId, long connectionId, long nativeId);

    boolean existsByWorkspaceIdAndConnectionIdAndNativeId(long workspaceId, long connectionId, long nativeId);
}
