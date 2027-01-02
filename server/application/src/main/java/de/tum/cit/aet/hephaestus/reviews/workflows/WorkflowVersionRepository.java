package de.tum.cit.aet.hephaestus.reviews.workflows;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Each method needs the bound workspace, or row security hides every row and refuses every write. */
@Transactional(readOnly = true)
interface WorkflowVersionRepository extends JpaRepository<WorkflowVersion, Long> {
    /** The Learning entries that the questions of each Workflow version rest on or help with. */
    String NAMED = """
        reviews.workflow_version_criterion asks CROSS JOIN LATERAL (
            SELECT basis.learning_entry_id FROM reviews.criterion_basis basis
            WHERE basis.workspace_id=asks.workspace_id AND basis.criterion_version_id=asks.criterion_version_id
            UNION SELECT relevant.learning_entry_id FROM reviews.criterion_learning relevant
            WHERE relevant.workspace_id=asks.workspace_id AND relevant.criterion_version_id=asks.criterion_version_id
        ) named
        """;

    /** A key with any history or a selection already belongs to the workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        WITH installed AS (
            INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,runtime_package,created_at)
            SELECT :workspaceId, item->>'workflow', 1, item->>'digest', item->'files', item->'runtimePackage', now()
            FROM jsonb_array_elements(CAST(:release AS jsonb)) item
            WHERE NOT EXISTS (SELECT FROM workflow_version v
                WHERE v.workspace_id=:workspaceId AND v.workflow_key=item->>'workflow')
              AND NOT EXISTS (SELECT FROM workflow_head h
                WHERE h.workspace_id=:workspaceId AND h.workflow_key=item->>'workflow')
            RETURNING workspace_id,workflow_key,id
        )
        INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision,active_version_id)
        SELECT workspace_id,workflow_key,0,id FROM installed
        """, nativeQuery = true)
    void installShipped(long workspaceId, String release);

    /** Adds the selection row of a key. It changes nothing when the key has one. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision)
        VALUES(:workspaceId,:workflowKey,0) ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    void addHead(@Param("workspaceId") long workspaceId, @Param("workflowKey") String workflowKey);

    interface Head {
        String getWorkflowKey();

        String getName();

        @Nullable
        Long getActiveVersionId();

        @Nullable
        Long getDraftVersionId();
    }

    /** Each key of the workspace with its two selections. The name is that of the draft, or else of the active one. */
    @Query(value = """
        SELECT h.workflow_key AS "workflowKey",
            coalesce(v.runtime_package->'graph'->>'name',h.workflow_key) AS name,
            h.active_version_id AS "activeVersionId",h.draft_version_id AS "draftVersionId"
        FROM workflow_head h LEFT JOIN workflow_version v
            ON v.workspace_id=h.workspace_id AND v.workflow_key=h.workflow_key
            AND v.id=coalesce(h.draft_version_id,h.active_version_id)
        WHERE h.workspace_id=:workspaceId ORDER BY h.workflow_key
        """, nativeQuery = true)
    List<Head> heads(@Param("workspaceId") long workspaceId);

    interface PracticeBasis {
        long getEntryId();

        long getVersionId();
    }

    /** The words that the selected version actually checks, even after an edit to a practice. */
    @Query(value = """
        SELECT DISTINCT b.learning_entry_id AS "entryId",b.learning_entry_version_id AS "versionId"
        FROM workflow_version v
        JOIN reviews.workflow_version_criterion w ON w.workspace_id=v.workspace_id AND w.workflow_version_id=v.id
        JOIN reviews.criterion_basis b ON b.workspace_id=w.workspace_id AND b.criterion_version_id=w.criterion_version_id
        WHERE v.workspace_id=:workspaceId AND v.workflow_key=:key AND v.id=:versionId
          AND b.learning_entry_version_id IS NOT NULL
        """, nativeQuery = true)
    List<PracticeBasis> practiceBasis(
            @Param("workspaceId") long workspaceId, @Param("key") String key, @Param("versionId") long versionId);

    interface PracticeLink {
        String getKey();

        long getVersionId();
    }

    /** The published version of each practice that a question of the version in use or of the draft names. */
    @Query(value = """
        SELECT DISTINCT entry.key AS "key",entry.current_version_id AS "versionId"
        FROM workflow_head h JOIN
        """ + NAMED + """
          ON asks.workspace_id=h.workspace_id AND asks.workflow_version_id IN (h.active_version_id,h.draft_version_id)
        JOIN learning_entry_view entry ON entry.workspace_id=asks.workspace_id AND entry.id=named.learning_entry_id
        WHERE h.workspace_id=:workspaceId AND h.workflow_key=:workflowKey AND entry.type='PRACTICE'
          AND entry.current_version_id IS NOT NULL
        """, nativeQuery = true)
    List<PracticeLink> practicesOf(@Param("workspaceId") long workspaceId, @Param("workflowKey") String workflowKey);

    Optional<WorkflowVersion> findByWorkspaceIdAndWorkflowKeyAndId(long workspaceId, String workflowKey, long id);

    Optional<WorkflowVersion> findByWorkspaceIdAndWorkflowKeyAndDigest(
            long workspaceId, String workflowKey, String digest);

    Optional<WorkflowVersion> findFirstByWorkspaceIdAndWorkflowKeyOrderByVersionDesc(
            long workspaceId, String workflowKey);

    @Query("""
        select new de.tum.cit.aet.hephaestus.reviews.workflows.RuntimePackages$Published(w.id,w.workflowKey,w.runtimePackage)
        from WorkflowVersion w
        where w.workspaceId = :workspaceId and w.id = :id and w.runtimePackage is not null
        """)
    Optional<RuntimePackages.Published> published(long workspaceId, long id);

    @Query("""
        select new de.tum.cit.aet.hephaestus.reviews.workflows.RuntimePackages$Published(w.id,w.workflowKey,w.runtimePackage)
        from WorkflowVersion w
        where w.workspaceId = :workspaceId and w.id in :ids and w.runtimePackage is not null
        """)
    List<RuntimePackages.Published> publishedIn(long workspaceId, Collection<Long> ids);

    interface Selection {
        long getLearningVersionId();

        long getVersionId();
    }

    /** The Workflow in use that asks about each Learning version. Without one, the version has no row. */
    @Query(value = """
        SELECT DISTINCT ON (version.id) version.id AS "learningVersionId",h.active_version_id AS "versionId"
        FROM learning_entry_version_view version JOIN
        """ + NAMED + """
          ON asks.workspace_id=version.workspace_id AND named.learning_entry_id=version.learning_entry_id
        JOIN workflow_head h ON h.workspace_id=asks.workspace_id AND h.active_version_id=asks.workflow_version_id
        WHERE version.workspace_id=:workspaceId AND version.id IN (:learningVersionIds)
        ORDER BY version.id,h.workflow_key
        """, nativeQuery = true)
    List<Selection> active(long workspaceId, Collection<Long> learningVersionIds);

    /** Whether a question of this Workflow version names the entry of the Learning version. */
    @Query(value = """
        SELECT EXISTS (SELECT FROM learning_entry_version_view version JOIN
        """ + NAMED + """
          ON asks.workspace_id=version.workspace_id AND named.learning_entry_id=version.learning_entry_id
        WHERE version.workspace_id=:workspaceId AND version.id=:learningVersionId AND asks.workflow_version_id=:id)
        """, nativeQuery = true)
    boolean asksAbout(long workspaceId, long id, long learningVersionId);

    /** The function demands the admission of a workspace purge. */
    @Query(value = "SELECT CAST(public.delete_workflows(:workspaceId) AS text)", nativeQuery = true)
    String deleteAll(@Param("workspaceId") long workspaceId);
}
