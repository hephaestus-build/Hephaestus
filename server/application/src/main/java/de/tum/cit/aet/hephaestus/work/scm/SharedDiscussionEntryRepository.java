package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Reads which entries of one item's discussion still exist, through the item in its workspace. */
interface SharedDiscussionEntryRepository extends Repository<Issue, Long> {
    /** The kind is the name of a {@code DiscussionEntries.Kind}. */
    record Row(String kind, long id) {}

    /** The entries to look for. The query reads the ids of each kind as one array. */
    record Requested(Set<Entry> entries) {
        public Long[] issueComments() {
            return ids(Kind.ISSUE_COMMENT);
        }

        public Long[] inlineComments() {
            return ids(Kind.INLINE_COMMENT);
        }

        public Long[] decisions() {
            return ids(Kind.REVIEW_DECISION);
        }

        public Long[] linkedIssues() {
            return ids(Kind.LINKED_ISSUE);
        }

        private Long[] ids(Kind kind) {
            return entries.stream()
                    .filter(entry -> entry.kind() == kind)
                    .map(Entry::id)
                    .toArray(Long[]::new);
        }
    }

    @NativeQuery("""
            WITH target AS (SELECT i.id,i.provider_id FROM issue i WHERE i.id=:workId AND i.deleted_at IS NULL)
            SELECT 'ISSUE_COMMENT' AS kind,c.native_id AS id FROM target t JOIN issue_comment c
              ON c.issue_id=t.id AND c.provider_id=t.provider_id WHERE c.native_id=ANY(CAST(:#{#requested.issueComments()} AS bigint[])) AND c.body ~ '[^[:space:]]'
            UNION ALL
            SELECT 'INLINE_COMMENT',c.native_id FROM target t JOIN pull_request_review_comment c
              ON c.pull_request_id=t.id AND c.provider_id=t.provider_id WHERE c.native_id=ANY(CAST(:#{#requested.inlineComments()} AS bigint[])) AND c.body ~ '[^[:space:]]' AND
            """ + PullRequestReviewCommentRepository.SUBMITTED + """

            UNION ALL
            SELECT 'REVIEW_DECISION',r.native_id FROM target t JOIN pull_request_review r
              ON r.pull_request_id=t.id AND r.provider_id=t.provider_id WHERE r.native_id=ANY(CAST(:#{#requested.decisions()} AS bigint[]))
            UNION ALL
            SELECT 'LINKED_ISSUE',i.id FROM target t JOIN issue i ON i.provider_id=t.provider_id
              JOIN item repository ON repository.workspace_id=:workspaceId AND repository.kind='scm.repository'
                AND repository.source_id=i.repository_id AND repository.removed_at IS NULL
              WHERE i.id=ANY(CAST(:#{#requested.linkedIssues()} AS bigint[])) AND i.deleted_at IS NULL
            """)
    List<Row> findPresent(
            @Param("workspaceId") long workspaceId,
            @Param("workId") long workId,
            @Param("requested") Requested requested);
}
