package de.tum.cit.aet.hephaestus.work.integrations.github;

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

/** The rows of GitHub behind the items of the index. */
@WorkspaceAgnostic("The stored rows of GitHub have no workspace. The caller found their ids through its own items")
@Transactional(readOnly = true)
interface GitHubStoredSourceRepository extends StoredSourceRows {
    @WorkspaceAgnostic("The caller found the ids through items of its own workspace")
    @NativeQuery("""
        SELECT w.id, 'github.issue' AS kind, w.repository_id, CAST(NULL AS bigint) AS change_id, w.number, w.title,
            w.html_url AS url, false AS draft, w.deleted_at IS NOT NULL AS deleted, false AS hidden,
            w.authored_text_erased AS erased, w.created_at, w.updated_at, CAST(NULL AS timestamptz) AS merged_at,
            CAST(NULL AS text) AS revision
        FROM github.issue w WHERE w.id IN (:ids)
        UNION ALL
        SELECT w.id, 'github.pull_request', w.repository_id, NULL, w.number, w.title, w.html_url,
            coalesce(w.draft, false), w.deleted_at IS NOT NULL, false, w.authored_text_erased, w.created_at,
            w.updated_at, w.merged_at, w.head_sha
        FROM github.pull_request w WHERE w.id IN (:ids)
        UNION ALL
        SELECT review.id, 'github.pull_request_review', w.repository_id, w.id, w.number, w.title, review.html_url, false,
            w.deleted_at IS NOT NULL, false, w.authored_text_erased OR review.authored_text_erased,
            review.submitted_at, NULL, w.merged_at, review.commit_id
        FROM github.review review JOIN github.pull_request w ON w.id = review.pull_request_id
        WHERE review.id IN (:ids)
        """)
    @Override
    List<Row> findSources(Collection<Long> ids);

    @WorkspaceAgnostic("The caller found the repository through its own workspace")
    @NativeQuery(
            "SELECT id FROM github.issue WHERE repository_id = :repositoryId AND number = :number AND deleted_at IS NULL")
    Optional<Long> findIssue(long repositoryId, int number);

    @WorkspaceAgnostic("The caller found the repository through its own workspace")
    @NativeQuery(
            "SELECT id FROM github.pull_request WHERE repository_id = :repositoryId AND number = :number AND deleted_at IS NULL")
    Optional<Long> findChange(long repositoryId, int number);

    @WorkspaceAgnostic("The caller found the repository through its own workspace")
    @NativeQuery(
            "SELECT id FROM github.issue WHERE repository_id = :repositoryId AND deleted_at IS NULL ORDER BY created_at, id")
    List<Long> findLiveIssues(long repositoryId);

    @WorkspaceAgnostic("The caller found the repository through its own workspace")
    @NativeQuery(
            "SELECT id FROM github.pull_request WHERE repository_id = :repositoryId AND deleted_at IS NULL ORDER BY created_at, id")
    List<Long> findLiveChanges(long repositoryId);

    @WorkspaceAgnostic("The caller found the ids through items of its own workspace")
    @NativeQuery("""
        SELECT link.pull_request_id AS change_id, link.issue_id FROM github.pull_request_closing_issue link
        WHERE link.pull_request_id IN (:ids) OR link.issue_id IN (:ids)
        """)
    List<Closing> findClosings(Collection<Long> ids);

    record MonitoredRow(long monitorId, long connectionId, String path, long repositoryId) {}

    @NativeQuery("""
        SELECT m.id AS monitor_id, m.connection_id, m.name_with_owner AS path, r.id AS repository_id
        FROM github.connected_repository m
        JOIN workspace_source_provider s USING (workspace_id, connection_id, provider_id)
        JOIN github.repository r ON r.provider_id = m.provider_id AND r.native_id = m.native_id
        WHERE m.workspace_id = :workspaceId
        """)
    List<MonitoredRow> findMonitored(long workspaceId);

    @NativeQuery("""
        SELECT m.workspace_id, m.connection_id FROM github.connected_repository m
        JOIN workspace_source_provider s USING (workspace_id, connection_id, provider_id)
        WHERE m.provider_id = :providerId AND m.native_id = :nativeId AND m.name_with_owner = :path
          AND s.sync_problem IS NULL AND (CAST(:workspaceId AS bigint) IS NULL OR m.workspace_id = :workspaceId)
        ORDER BY m.workspace_id, m.id FOR KEY SHARE OF m NOWAIT
        """)
    @Transactional(propagation = Propagation.MANDATORY)
    List<Reader> claimReaders(long providerId, long nativeId, String path, @Nullable Long workspaceId);
}
