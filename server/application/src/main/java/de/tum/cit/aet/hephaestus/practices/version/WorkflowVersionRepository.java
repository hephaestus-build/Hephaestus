package de.tum.cit.aet.hephaestus.practices.version;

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

/**
 * The derived methods need the bound workspace, or row security hides every row and refuses every write. The queries go
 * through a database function that takes the workspace, so they answer in the transaction of a person or a team too.
 */
@Transactional(readOnly = true)
interface WorkflowVersionRepository extends JpaRepository<WorkflowVersion, Long> {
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

    interface PracticeLink {
        String getKind();

        String getSlug();

        long getVersionId();
    }

    /** The current version of each practice that this key reviews. A practice with no package belongs to 'default'. */
    @Query(value = """
        SELECT p.kind AS kind,p.slug AS slug,p.current_version_id AS "versionId" FROM practice p JOIN practice_version v
          ON v.workspace_id=p.workspace_id AND v.id=p.current_version_id
        LEFT JOIN workflow_version w ON w.workspace_id=p.workspace_id AND w.id=v.workflow_version_id
        WHERE p.workspace_id=:workspaceId AND coalesce(w.workflow_key,'default')=:workflowKey ORDER BY p.id
        """, nativeQuery = true)
    List<PracticeLink> practicesOf(@Param("workspaceId") long workspaceId, @Param("workflowKey") String workflowKey);

    /** Whether the current version of a practice, also of a draft practice, has this package. */
    @Query(value = """
        SELECT EXISTS (SELECT FROM practice p JOIN practice_version v
          ON v.workspace_id=p.workspace_id AND v.id=p.current_version_id
        WHERE p.workspace_id=:workspaceId AND v.workflow_version_id=:id)
        """, nativeQuery = true)
    boolean isCurrentInPractice(@Param("workspaceId") long workspaceId, @Param("id") long id);

    Optional<WorkflowVersion> findByWorkspaceIdAndWorkflowKeyAndId(long workspaceId, String workflowKey, long id);

    Optional<WorkflowVersion> findByWorkspaceIdAndWorkflowKeyAndDigest(
            long workspaceId, String workflowKey, String digest);

    Optional<WorkflowVersion> findFirstByWorkspaceIdAndWorkflowKeyOrderByVersionDesc(
            long workspaceId, String workflowKey);

    @Query("""
        select new de.tum.cit.aet.hephaestus.practices.version.RuntimePackages$Published(w.id,w.workflowKey,w.runtimePackage)
        from WorkflowVersion w
        where w.workspaceId = :workspaceId and w.id = :id and w.runtimePackage is not null
        """)
    Optional<RuntimePackages.Published> published(long workspaceId, long id);

    @Query("""
        select new de.tum.cit.aet.hephaestus.practices.version.RuntimePackages$Published(w.id,w.workflowKey,w.runtimePackage)
        from WorkflowVersion w
        where w.workspaceId = :workspaceId and w.id in :ids and w.runtimePackage is not null
        """)
    List<RuntimePackages.Published> publishedIn(long workspaceId, Collection<Long> ids);

    interface Selection {
        long getPracticeVersionId();

        @Nullable
        Long getVersionId();

        @Nullable
        String getWorkflowKey();

        @Nullable
        String getBlocked();
    }

    @Query(value = """
        SELECT p.id AS "practiceVersionId",h.active_version_id AS "versionId",h.workflow_key AS "workflowKey",
          CASE WHEN p.definition->>'script' IS NOT NULL THEN 'LEGACY_SCRIPT'
            WHEN h.active_blocked_reason='READ_ONLY'
              THEN COALESCE(h.conversion_refusals->>CAST(authored.id AS text), h.active_blocked_reason)
            WHEN h.active_blocked_reason IS NOT NULL THEN h.active_blocked_reason
            WHEN h.active_version_id IS NULL THEN 'UNSUPPORTED'
            WHEN p.workflow_version_id IS NOT NULL AND authored.runtime_package IS NULL AND NOT EXISTS (
              SELECT FROM workflow_version successor
              WHERE successor.workspace_id=p.workspace_id AND successor.workflow_key=authored.workflow_key
                AND successor.runtime_package->>'convertedFrom'=CAST(authored.id AS text)
            ) THEN COALESCE(h.conversion_refusals->>CAST(authored.id AS text), 'UNSUPPORTED')
          END AS blocked FROM practice_version p
        LEFT JOIN workflow_version authored ON authored.workspace_id=p.workspace_id AND authored.id=p.workflow_version_id
        LEFT JOIN workflow_head h ON h.workspace_id=p.workspace_id
          AND h.workflow_key=CASE WHEN p.workflow_version_id IS NULL THEN 'default' ELSE authored.workflow_key END
        WHERE p.workspace_id=:workspaceId AND p.id IN (:practiceVersionIds)
        """, nativeQuery = true)
    List<Selection> active(long workspaceId, Collection<Long> practiceVersionIds);

    interface Stored {
        long getId();

        String getWorkflowKey();

        int getVersion();

        String getDigest();

        String getFiles();
    }

    /** The newest version of each package of the workspace, by key. */
    @Query(value = """
        SELECT DISTINCT ON (w.workflow_key) w.id AS id, w.workflow_key AS "workflowKey", w.version AS version,
            w.digest AS digest, CAST(w.files AS text) AS files
        FROM workflow_version w WHERE w.workspace_id = :workspaceId
        ORDER BY w.workflow_key, w.version DESC
        """, nativeQuery = true)
    List<Stored> newest(@Param("workspaceId") long workspaceId);

    interface Pinned extends Stored {
        long getPracticeVersionId();

        String getPracticeKey();
    }

    @Query(value = """
        SELECT v.id AS "practiceVersionId", v.workflow_practice_key AS "practiceKey", w.id AS id,
            w.workflow_key AS "workflowKey", w.version AS version, w.digest AS digest,
            CAST(w.files AS text) AS files
        FROM practice_version v
        JOIN public.practice_workflows(:workspaceId, ARRAY(
            SELECT named.workflow_version_id FROM practice_version named
            WHERE named.workspace_id = :workspaceId AND named.id IN (:versionIds)
              AND named.workflow_version_id IS NOT NULL)) w ON w.id = v.workflow_version_id
        WHERE v.workspace_id = :workspaceId AND v.id IN (:versionIds)
        """, nativeQuery = true)
    List<Pinned> pinned(@Param("workspaceId") long workspaceId, @Param("versionIds") Collection<Long> versionIds);

    interface FileDigest {
        long getId();

        String getWorkflowKey();

        int getVersion();

        String getPath();

        String getDigest();
    }

    @Query(value = """
        SELECT w.id AS id, w.workflow_key AS "workflowKey", w.version AS version, f.key AS path,
               encode(sha256(convert_to(f.value, 'UTF8')), 'hex') AS digest
        FROM public.practice_workflows(:workspaceId, CAST(:ids AS bigint[])) w
        CROSS JOIN LATERAL jsonb_each_text(w.files) f
        WHERE w.workspace_id = :workspaceId
        """, nativeQuery = true)
    List<FileDigest> fileDigests(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    @Query(
            value = "SELECT w.workflow_key FROM public.practice_workflows(:workspaceId, ARRAY[CAST(:id AS bigint)]) w",
            nativeQuery = true)
    Optional<String> keyOf(@Param("workspaceId") long workspaceId, @Param("id") long id);

    /** All files of one package, as the JSON object that stores them. */
    @Query(
            value = "SELECT CAST(w.files AS text) FROM public.practice_workflows(:workspaceId, ARRAY[CAST(:id AS"
                    + " bigint)]) w",
            nativeQuery = true)
    Optional<String> files(@Param("workspaceId") long workspaceId, @Param("id") long id);
}
