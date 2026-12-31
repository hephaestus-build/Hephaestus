package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredSourceRows;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredRepositories.Reader;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredSources.Closing;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The rows of GitLab behind the items of the index. */
@WorkspaceAgnostic("The stored rows of GitLab have no workspace. The caller found their ids through its own items")
interface GitLabStoredSourceRepository extends StoredSourceRows {
    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its project is authorized before use")
    @NativeQuery("""
        SELECT w.id, 'scm.issue' AS kind, w.project_id AS repository_id, CAST(NULL AS bigint) AS change_id,
            w.iid AS number, w.title, w.web_url AS url, false AS draft, w.deleted_at IS NOT NULL AS deleted,
            w.confidential AS hidden, w.authored_text_erased AS erased, w.created_at, w.updated_at,
            CAST(NULL AS timestamptz) AS merged_at, CAST(NULL AS text) AS revision
        FROM gitlab.issue w WHERE w.id IN (:ids)
        UNION ALL
        SELECT w.id, 'scm.pull_request', w.project_id, NULL, w.iid, w.title, w.web_url, w.draft,
            w.deleted_at IS NOT NULL, false, w.authored_text_erased, w.created_at, w.updated_at, w.merged_at, w.head_sha
        FROM gitlab.merge_request w WHERE w.id IN (:ids)
        UNION ALL
        SELECT given.id, 'scm.pull_request_review', w.project_id, w.id, w.iid, w.title, w.web_url, false,
            w.deleted_at IS NOT NULL, false, w.authored_text_erased, given.approved_at, NULL, w.merged_at, NULL
        FROM gitlab.approval given JOIN gitlab.merge_request w ON w.id = given.merge_request_id WHERE given.id IN (:ids)
        UNION ALL
        SELECT d.id, 'scm.pull_request_review', w.project_id, w.id, w.iid, w.title, first.web_url, false,
            w.deleted_at IS NOT NULL, false, w.authored_text_erased OR first.authored_text_erased, first.created_at,
            NULL, w.merged_at, first.commit_sha
        FROM gitlab.discussion d JOIN gitlab.merge_request w ON w.id = d.merge_request_id
        JOIN LATERAL (SELECT n.* FROM gitlab.note n WHERE n.discussion_id = d.id
            ORDER BY n.created_at, n.native_id LIMIT 1) first ON first.new_path IS NOT NULL OR first.old_path IS NOT NULL
        WHERE d.id IN (:ids)
        """)
    @Override
    List<Row> findSources(Collection<Long> ids);

    @WorkspaceAgnostic(
            "The caller authorized this project through its own connection before it reads the project's work")
    @NativeQuery(
            "SELECT id FROM gitlab.issue WHERE project_id = :repositoryId AND iid = :number AND deleted_at IS NULL")
    Optional<Long> findIssue(long repositoryId, int number);

    @WorkspaceAgnostic(
            "The caller authorized this project through its own connection before it reads the project's work")
    @NativeQuery(
            "SELECT id FROM gitlab.merge_request WHERE project_id = :repositoryId AND iid = :number AND deleted_at IS NULL")
    Optional<Long> findChange(long repositoryId, int number);

    @WorkspaceAgnostic(
            "The caller authorized this project through its own connection before it reads the project's work")
    @NativeQuery(
            "SELECT id FROM gitlab.issue WHERE project_id = :repositoryId AND deleted_at IS NULL ORDER BY created_at, id")
    List<Long> findLiveIssues(long repositoryId);

    @WorkspaceAgnostic(
            "The caller authorized this project through its own connection before it reads the project's work")
    @NativeQuery(
            "SELECT id FROM gitlab.merge_request WHERE project_id = :repositoryId AND deleted_at IS NULL ORDER BY created_at, id")
    List<Long> findLiveChanges(long repositoryId);

    @WorkspaceAgnostic("Reads the stored rows of an indexed item; its project is authorized before use")
    @NativeQuery("""
        SELECT link.merge_request_id AS change_id, link.issue_id FROM gitlab.merge_request_closing_issue link
        WHERE link.merge_request_id IN (:ids) OR link.issue_id IN (:ids)
        """)
    List<Closing> findClosings(Collection<Long> ids);

    record MonitoredRow(long monitorId, long connectionId, String path, long repositoryId) {}

    @NativeQuery("""
        SELECT m.id AS monitor_id, m.connection_id, m.path_with_namespace AS path, r.id AS repository_id
        FROM gitlab.connected_project m
        JOIN workspace_source_provider s USING (workspace_id, connection_id, provider_id)
        JOIN gitlab.project r ON r.provider_id = m.provider_id AND r.native_id = m.native_id
        WHERE m.workspace_id = :workspaceId
        """)
    List<MonitoredRow> findMonitored(long workspaceId);

    @NativeQuery("""
        SELECT m.workspace_id, m.connection_id FROM gitlab.connected_project m
        JOIN workspace_source_provider s USING (workspace_id, connection_id, provider_id)
        WHERE m.provider_id = :providerId AND m.native_id = :nativeId AND m.path_with_namespace = :path
          AND s.sync_problem IS NULL AND (CAST(:workspaceId AS bigint) IS NULL OR m.workspace_id = :workspaceId)
        ORDER BY m.workspace_id, m.id FOR KEY SHARE OF m NOWAIT
        """)
    @Transactional(propagation = Propagation.MANDATORY)
    List<Reader> claimReaders(long providerId, long nativeId, String path, @Nullable Long workspaceId);
}
