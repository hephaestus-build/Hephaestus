package de.tum.cit.aet.hephaestus.work.integrations.scm;

import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository.KindNames;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

interface ScmEvidenceStore extends Repository<Issue, Long> {
    record Work(
            long id,
            long providerId,
            long repositoryId,
            String repositoryPath,
            @Nullable String repoUrl,
            @Nullable String url,
            int number,
            String title,
            boolean draft,
            @Nullable String base,
            @Nullable String head,
            @Nullable String sha,
            @Nullable Instant observedAt,
            @Nullable String checks,
            @Nullable String state,
            @Nullable String checked,
            @Nullable String merge,
            @Nullable Boolean whole,
            @Nullable String notes,
            @Nullable Instant discussionAt) {}

    @NativeQuery("""
        SELECT w.id,w.provider_id,r.id AS repository_id,r.name_with_owner,r.html_url,w.html_url,w.number,
               w.title,coalesce(w.is_draft,false),w.base_ref_name,w.head_ref_name,w.head_ref_oid,
               w.read_whole_at,CASE WHEN :header AND octet_length(CAST(w.head_check_runs AS text))<=131072 THEN CAST(w.head_check_runs AS text) END,w.head_check_state,w.head_check_sha,w.merge_state_status,w.discussion_read_whole,w.discussion_unstored_notes,w.discussions_observed_at
        FROM item i
        JOIN item p ON p.workspace_id=i.workspace_id AND p.removed_at IS NULL
          AND p.id=CASE WHEN i.kind=:#{#kinds.review()} THEN i.parent_id ELSE i.id END
          AND p.kind=CASE WHEN i.kind=:#{#kinds.review()} THEN :#{#kinds.pullRequest()} ELSE i.kind END
        JOIN issue w ON w.id=p.source_id AND w.deleted_at IS NULL AND NOT w.authored_text_erased AND NOT w.hidden_as_confidential
          AND w.issue_type=CASE WHEN p.kind=:#{#kinds.pullRequest()} THEN 'PULL_REQUEST' ELSE 'ISSUE' END
        JOIN item parent ON parent.workspace_id=p.workspace_id AND parent.id=p.parent_id
          AND parent.source_id=w.repository_id AND parent.kind=:#{#kinds.repository()} AND parent.removed_at IS NULL
        JOIN repository r ON r.id=parent.source_id AND r.provider_id=w.provider_id
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId AND EXISTS (SELECT FROM item_reader r WHERE r.item_id=i.id AND r.connection_id=:connectionId AND r.ended_at IS NULL) AND i.source_tool=:tool AND i.removed_at IS NULL
          AND length(w.title)<=512 AND length(r.name_with_owner)<=512
          AND (i.kind<>:#{#kinds.review()} OR EXISTS (SELECT 1 FROM pull_request_review pr WHERE pr.id=i.source_id
             AND pr.provider_id=w.provider_id AND pr.pull_request_id=w.id))
        """)
    Optional<Work> work(long workspaceId, long itemId, long connectionId, String tool, KindNames kinds, boolean header);

    /** No partial index can establish an occurrence in the ordered comment record. */
    @NativeQuery("""
        SELECT count(*) BETWEEN 1 AND 48 AND sum(bytes)<=131072 AND bool_and(allowed IS TRUE)
        FROM (
          SELECT octet_length(c.body)+coalesce(octet_length(c.diff_hunk),0) AS bytes,
                 c.provider_id=w.provider_id AND c.author_id IS NOT NULL AND c.body IS NOT NULL
                 AND NOT c.authored_text_erased AND length(c.path)<=1024 AND t.provider_id=w.provider_id
                 AND t.pull_request_id=w.id AND t.id IS NOT NULL AND
        """ + PullRequestReviewCommentRepository.SUBMITTED + """

                 AND (c.in_reply_to_id IS NULL OR (parent.pull_request_id=w.id
                     AND parent.thread_id=t.id AND parent.provider_id=w.provider_id)) AS allowed
          FROM item i JOIN issue w ON i.source_id=w.id
          JOIN pull_request_review_comment c ON c.pull_request_id=w.id
          LEFT JOIN pull_request_review_thread t ON t.id=c.thread_id
          LEFT JOIN pull_request_review_comment parent ON parent.id=c.in_reply_to_id
          WHERE i.workspace_id=:workspaceId AND EXISTS (SELECT FROM item_reader r WHERE r.item_id=i.id AND r.connection_id=:connectionId AND r.ended_at IS NULL) AND i.kind=:pull AND i.removed_at IS NULL AND w.id=:id
          LIMIT 49
        ) windowed
        """)
    boolean boundedComments(long workspaceId, long connectionId, long id, String pull);

    record ThreadState(
            long commentId,
            String state,
            @Nullable Instant changedAt,
            @Nullable Integer startLine,
            @Nullable String originalCommit,
            @Nullable String url) {}

    @NativeQuery("""
        SELECT c.id,t.state,t.resolution_changed_at,c.start_line,c.original_commit_id,c.html_url
        FROM item i JOIN issue w ON i.source_id=w.id AND w.deleted_at IS NULL
        JOIN pull_request_review_thread t ON t.pull_request_id=w.id AND t.provider_id=w.provider_id
        JOIN pull_request_review_comment c ON c.thread_id=t.id AND c.pull_request_id=w.id AND c.provider_id=w.provider_id
        WHERE i.workspace_id=:workspaceId AND EXISTS (SELECT FROM item_reader r WHERE r.item_id=i.id AND r.connection_id=:connectionId AND r.ended_at IS NULL) AND i.kind=:pull AND i.removed_at IS NULL AND w.id=:id AND t.id=:threadId AND NOT c.authored_text_erased AND
        """ + PullRequestReviewCommentRepository.SUBMITTED)
    List<ThreadState> thread(long workspaceId, long connectionId, long id, String pull, long threadId);
}
