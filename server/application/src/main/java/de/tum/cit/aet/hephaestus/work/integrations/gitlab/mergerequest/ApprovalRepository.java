package de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The approvals of merge requests. A caller proves its connection and holds the row of the merge request. */
@WorkspaceAgnostic(
        "Merge requests are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface ApprovalRepository extends JpaRepository<Approval, Long> {
    @WorkspaceAgnostic("A proved sync or event, or the reader of an indexed item, names one merge request")
    @EntityGraph(attributePaths = {"user", "mergeRequest.author"})
    List<Approval> findByMergeRequest_Id(long mergeRequestId);

    /** The ids alone, for an erasure: a loaded approval would still name the merge request that the erasure deletes. */
    @WorkspaceAgnostic("A proved sync or event names one merge request")
    @Query("SELECT a.id FROM Approval a WHERE a.mergeRequest.id = :mergeRequestId")
    List<Long> findIds(@Param("mergeRequestId") long mergeRequestId);

    @Query("""
            SELECT a FROM Approval a JOIN FETCH a.user JOIN FETCH a.mergeRequest m LEFT JOIN FETCH m.author
            WHERE a.id IN :ids
            """)
    List<Approval> findForEvidence(@Param("ids") Collection<Long> ids);
}
