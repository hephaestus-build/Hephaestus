package de.tum.cit.aet.hephaestus.practices.version;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * The derived methods need the bound workspace, or row security hides every row and refuses every write. The queries go
 * through a database function that takes the workspace, so they answer in the transaction of a person or a team too.
 */
interface WorkflowVersionRepository extends JpaRepository<WorkflowVersion, Long> {
    Optional<WorkflowVersion> findByWorkspaceIdAndWorkflowKeyAndDigest(
            long workspaceId, String workflowKey, String digest);

    Optional<WorkflowVersion> findFirstByWorkspaceIdAndWorkflowKeyOrderByVersionDesc(
            long workspaceId, String workflowKey);

    interface Pinned {
        long getPracticeVersionId();

        String getPracticeKey();

        long getId();

        String getWorkflowKey();

        int getVersion();

        String getDigest();

        String getManifest();
    }

    @Query(value = """
        SELECT v.id AS "practiceVersionId", v.workflow_practice_key AS "practiceKey", w.id AS id,
            w.workflow_key AS "workflowKey", w.version AS version, w.digest AS digest,
            w.files ->> 'workflow.json' AS manifest
        FROM practice_version v
        JOIN public.practice_workflows(:workspaceId, ARRAY(
            SELECT named.workflow_version_id FROM practice_version named
            WHERE named.workspace_id = :workspaceId AND named.id IN (:versionIds)
              AND named.workflow_version_id IS NOT NULL)) w ON w.id = v.workflow_version_id
        WHERE v.workspace_id = :workspaceId AND v.id IN (:versionIds)
        """, nativeQuery = true)
    List<Pinned> pinned(@Param("workspaceId") long workspaceId, @Param("versionIds") Collection<Long> versionIds);

    /** All files of one package, as the JSON object that stores them. */
    @Query(
            value =
                    "SELECT CAST(w.files AS text) FROM public.practice_workflows(:workspaceId, ARRAY[CAST(:id AS bigint)]) w",
            nativeQuery = true)
    Optional<String> files(@Param("workspaceId") long workspaceId, @Param("id") long id);
}
