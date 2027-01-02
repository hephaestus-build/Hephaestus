package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

/** The approvals of merge requests. A caller proves its connection and holds the row of the merge request. */
@WorkspaceAgnostic(
        "Merge requests are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface ApprovalRepository extends JpaRepository<Approval, Long> {
    @WorkspaceAgnostic("A proved sync or event, or the reader of an indexed item, names one merge request")
    @EntityGraph(attributePaths = {"user", "mergeRequest.author"})
    List<Approval> findByMergeRequest_Id(long mergeRequestId);
}
