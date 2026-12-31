package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredSources.Closing;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/** The rows behind the items of the tools that share their tables. */
@WorkspaceAgnostic("The stored rows of a tool have no workspace. The caller found their ids through its own items")
interface SharedStoredSourceRepository extends Repository<Issue, Long> {
    interface Row {
        long getId();

        String getKind();

        long getRepositoryId();

        @Nullable
        Long getChangeId();

        int getNumber();

        @Nullable
        String getTitle();

        @Nullable
        String getUrl();

        boolean getDraft();

        boolean getDeleted();

        boolean getHidden();

        boolean getErased();

        @Nullable
        Instant getCreatedAt();

        @Nullable
        Instant getUpdatedAt();

        @Nullable
        Instant getMergedAt();

        @Nullable
        String getRevision();
    }

    @NativeQuery("""
        SELECT w.id, CASE w.issue_type WHEN 'PULL_REQUEST' THEN 'scm.pull_request' ELSE 'scm.issue' END AS kind,
            w.repository_id, CAST(NULL AS bigint) AS change_id, w.number, w.title, w.html_url AS url,
            coalesce(w.is_draft, false) AS draft, w.deleted_at IS NOT NULL AS deleted, w.hidden_as_confidential AS hidden,
            coalesce(w.authored_text_erased, false) AS erased, w.created_at, w.updated_at, w.merged_at,
            w.head_ref_oid AS revision
        FROM issue w JOIN repository r ON r.id = w.repository_id AND r.provider_id = w.provider_id
        WHERE w.id IN (:ids)
        UNION ALL
        SELECT review.id, 'scm.pull_request_review', w.repository_id, w.id, w.number, w.title, review.html_url,
            false, w.deleted_at IS NOT NULL, w.hidden_as_confidential,
            coalesce(w.authored_text_erased, false) OR coalesce(review.authored_text_erased, false),
            review.submitted_at, NULL, w.merged_at, review.commit_id
        FROM pull_request_review review
        JOIN issue w ON w.id = review.pull_request_id AND w.provider_id = review.provider_id
        JOIN repository r ON r.id = w.repository_id AND r.provider_id = w.provider_id
        WHERE review.id IN (:ids)
        """)
    List<Row> findSources(Collection<Long> ids);

    @NativeQuery("""
        SELECT w.id FROM issue w JOIN repository r ON r.id = w.repository_id AND r.provider_id = w.provider_id
        WHERE w.repository_id = :repositoryId AND w.issue_type = :type AND w.number = :number AND w.deleted_at IS NULL
        """)
    Optional<Long> findNumbered(long repositoryId, String type, int number);

    @NativeQuery("""
        SELECT w.id FROM issue w
        WHERE w.repository_id = :repositoryId AND w.issue_type = :type AND w.deleted_at IS NULL
        ORDER BY w.created_at, w.id
        """)
    List<Long> findLive(long repositoryId, String type);

    @NativeQuery("""
        SELECT link.pull_request_id AS change_id, link.issue_id FROM pull_request_closing_issue link
        WHERE link.pull_request_id IN (:ids) OR link.issue_id IN (:ids)
        """)
    List<Closing> findClosings(Collection<Long> ids);

    interface MonitoredRow {
        long getMonitorId();

        long getConnectionId();

        String getPath();

        long getRepositoryId();
    }

    @NativeQuery("""
        SELECT m.id AS monitor_id, m.connection_id, m.name_with_owner AS path, r.id AS repository_id
        FROM repository_to_monitor m
        JOIN workspace_source_provider s USING (workspace_id, connection_id, provider_id)
        JOIN repository r ON r.provider_id = m.provider_id AND r.native_id = m.native_id
        WHERE m.workspace_id = :workspaceId
        """)
    List<MonitoredRow> findMonitored(long workspaceId);
}
