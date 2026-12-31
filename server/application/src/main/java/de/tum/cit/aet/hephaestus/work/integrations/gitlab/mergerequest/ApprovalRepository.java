package de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** The approvals of merge requests. A caller proves its connection and holds the row of the merge request. */
@WorkspaceAgnostic(
        "Merge requests are shared by the workspaces of one GitLab server; a caller proves its connection first")
public interface ApprovalRepository extends JpaRepository<Approval, Long> {
    @EntityGraph(attributePaths = "user")
    List<Approval> findByMergeRequest_Id(long mergeRequestId);
}
