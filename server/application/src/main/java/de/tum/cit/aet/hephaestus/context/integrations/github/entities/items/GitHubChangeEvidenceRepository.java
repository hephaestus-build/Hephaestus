package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkRowsRepository.SUBMITTED;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The queries of {@link GitHubChangeEvidence}. The names of the item kinds are parameters. */
@Transactional(readOnly = true)
interface GitHubChangeEvidenceRepository extends Repository<PullRequest, Long> {
    /** This connection of the workspace reads the item {@code i} now. */
    String READ_NOW = """
            i.workspace_id=:workspaceId AND i.removed_at IS NULL AND EXISTS (
                SELECT FROM item_connection reads
                JOIN active_connection active ON active.workspace_id=reads.workspace_id
                    AND active.connection_id=reads.connection_id AND active.server_id=reads.server_id AND active.kind='GITHUB'
                WHERE reads.workspace_id=i.workspace_id AND reads.item_id=i.id AND reads.server_id=i.server_id
                    AND reads.connection_id=:connectionId)
            """;

    String ON_CHANGE = " i.kind=:change AND w.id=:changeId AND " + READ_NOW;

    /** The names of the item kinds. */
    record Kinds(String review, String change, String issue, String repository) {}

    @NativeQuery("""
            SELECT DISTINCT v.owner_id FROM (
                SELECT DISTINCT owner_id,workspace_id,connection_id,item_id,address->'address'->>'version' AS sha
                FROM artifact_reference WHERE workspace_id=:workspaceId AND owner_kind='WORK'
                  AND address->'address'->>'part'='change'
            ) v
            JOIN item i ON i.workspace_id=v.workspace_id AND i.id=v.item_id AND i.kind=:change
            JOIN github.pull_request w ON w.server_id=i.server_id AND w.native_id=i.native_number
            WHERE w.head_sha<>v.sha AND w.discussion_read_whole
              AND EXISTS (SELECT FROM artifact_reference head
                  WHERE head.workspace_id=v.workspace_id AND head.item_id=v.item_id AND head.connection_id=v.connection_id
                    AND head.owner_kind='WORK' AND head.address->'address'->>'part'='change'
                    AND head.address->'address'->>'member' IS NULL AND head.address->'address'->>'version'=w.head_sha)
              AND NOT EXISTS (SELECT FROM github.review_thread t
                     LEFT JOIN github.review_comment c ON c.thread_id=t.id
                     WHERE t.pull_request_id=w.id AND (v.sha IN (t.commit_sha,c.original_commit_id,c.commit_id)
                       OR coalesce(t.commit_sha,c.original_commit_id,c.commit_id) IS NULL))
            ORDER BY v.owner_id LIMIT :limit
            """)
    List<UUID> superseded(long workspaceId, String change, int limit);

    interface WorkRow {
        long getId();

        long getServerId();

        long getRepositoryId();

        String getNameWithOwner();

        @Nullable
        String getRepositoryUrl();

        @Nullable
        String getHtmlUrl();

        int getNumber();

        String getTitle();

        boolean getDraft();

        @Nullable
        String getBaseRefName();

        @Nullable
        String getHeadRefName();

        @Nullable
        String getHeadSha();

        @Nullable
        Instant getReadWholeAt();

        @Nullable
        String getChecksRuns();

        @Nullable
        String getChecksState();

        @Nullable
        String getChecksSha();

        @Nullable
        String getMergeStateStatus();

        @Nullable
        Boolean getDiscussionReadWhole();

        @Nullable
        Instant getDiscussionsObservedAt();
    }

    @NativeQuery("""
            SELECT w.id,w.server_id,r.id AS repository_id,r.name_with_owner,r.html_url AS repository_url,w.html_url,
                w.number,w.title,w.draft,w.base_ref_name,w.head_ref_name,w.head_sha,w.read_whole_at,
                CASE WHEN :header AND octet_length(CAST(w.checks_runs AS text))<=131072
                    THEN CAST(w.checks_runs AS text) END AS checks_runs,
                w.checks_state,w.checks_sha,w.merge_state_status,w.discussion_read_whole,w.discussions_observed_at
            FROM item i
            JOIN item_connection selected ON selected.workspace_id=i.workspace_id AND selected.item_id=i.id
                AND selected.connection_id=:connectionId
            JOIN item owner ON owner.workspace_id=i.workspace_id AND owner.removed_at IS NULL
                AND owner.id=CASE WHEN i.kind=:#{#kinds.review()} THEN selected.parent_item_id ELSE i.id END
                AND owner.kind=CASE WHEN i.kind=:#{#kinds.review()} THEN :#{#kinds.change()} ELSE i.kind END
            JOIN (SELECT :#{#kinds.issue()} AS kind,id,server_id,native_id,repository_id,html_url,number,title,false AS draft,
                    NULL AS base_ref_name,NULL AS head_ref_name,NULL AS head_sha,CAST(NULL AS timestamptz) AS read_whole_at,
                    CAST(NULL AS jsonb) AS checks_runs,NULL AS checks_state,NULL AS checks_sha,
                    NULL AS merge_state_status,discussion_read_whole,discussions_observed_at,
                    deleted_at IS NOT NULL OR authored_text_erased AS hidden
                FROM github.issue
                UNION ALL SELECT :#{#kinds.change()},id,server_id,native_id,repository_id,html_url,number,title,coalesce(draft,false),
                    base_ref_name,head_ref_name,head_sha,read_whole_at,checks_runs,checks_state,checks_sha,
                    merge_state_status,discussion_read_whole,discussions_observed_at,
                    deleted_at IS NOT NULL OR authored_text_erased
                FROM github.pull_request) w
                ON w.server_id=owner.server_id AND w.native_id=owner.native_number AND w.kind=owner.kind
                AND NOT w.hidden
            JOIN item_connection held ON held.workspace_id=owner.workspace_id AND held.item_id=owner.id
                AND held.connection_id=selected.connection_id
            JOIN item parent ON parent.workspace_id=owner.workspace_id AND parent.id=held.parent_item_id
                AND parent.kind=:#{#kinds.repository()} AND parent.removed_at IS NULL
            JOIN github.repository r ON r.id=w.repository_id AND r.server_id=w.server_id
            WHERE i.id=:itemId AND i.source_tool=:tool AND parent.server_id=r.server_id AND parent.native_number=r.native_id AND length(w.title)<=512 AND length(r.name_with_owner)<=512
                AND (i.kind<>:#{#kinds.review()} OR EXISTS (SELECT 1 FROM github.review v
                    WHERE v.native_id=i.native_number AND v.server_id=w.server_id AND v.pull_request_id=w.id))
                AND
            """ + READ_NOW)
    Optional<WorkRow> findWork(
            long workspaceId, long connectionId, long itemId, String tool, boolean header, Kinds kinds);

    @NativeQuery("""
            SELECT count(*) BETWEEN 1 AND 48 AND sum(bytes)<=131072 AND bool_and(allowed IS TRUE) FROM (
                SELECT octet_length(c.body)+coalesce(octet_length(c.diff_hunk),0) AS bytes,
                    c.server_id=w.server_id AND c.author_id IS NOT NULL AND c.body IS NOT NULL
                    AND NOT c.authored_text_erased AND length(c.path)<=1024 AND t.id IS NOT NULL
                    AND t.server_id=w.server_id AND t.pull_request_id=w.id
                    AND (c.in_reply_to_id IS NULL OR (answered.pull_request_id=w.id AND answered.thread_id=t.id
                        AND answered.server_id=w.server_id))
                    AND
            """ + SUBMITTED + """
                    AS allowed
                FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND w.native_id=i.native_number
                JOIN github.review_comment c ON c.pull_request_id=w.id
                LEFT JOIN github.review_thread t ON t.id=c.thread_id
                LEFT JOIN github.review_comment answered ON answered.id=c.in_reply_to_id
                WHERE
            """ + ON_CHANGE + " LIMIT 49) windowed")
    boolean hasBoundedComments(long workspaceId, long connectionId, String change, long changeId);

    interface ThreadRow {
        long getId();

        String getState();

        @Nullable
        Instant getResolutionChangedAt();

        @Nullable
        Integer getStartLine();

        @Nullable
        String getOriginalCommitId();

        @Nullable
        String getHtmlUrl();
    }

    @NativeQuery("""
            SELECT c.id,t.state,t.resolution_changed_at,c.start_line,c.original_commit_id,c.html_url
            FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND w.native_id=i.native_number AND w.deleted_at IS NULL
            JOIN github.review_thread t ON t.pull_request_id=w.id AND t.server_id=w.server_id
            JOIN github.review_comment c ON c.thread_id=t.id AND c.pull_request_id=w.id AND c.server_id=w.server_id
            WHERE t.id=:threadId AND NOT c.authored_text_erased AND
            """ + SUBMITTED + " AND " + ON_CHANGE)
    List<ThreadRow> findThread(long workspaceId, long connectionId, String change, long changeId, long threadId);
}
