package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Which workspace holds a root group. */
public interface WorkspaceGroupRepository extends JpaRepository<WorkspaceGroup, Long> {
    Optional<WorkspaceGroup> findByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    @WorkspaceAgnostic("Every workspace may read which workspace holds a group, so that a second claim is refused")
    Optional<WorkspaceGroup> findByGroupId(long groupId);
}
