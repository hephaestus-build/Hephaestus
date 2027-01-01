package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Which entries of one item's discussion GitLab's tables still have. */
@Transactional(readOnly = true)
interface GitLabDiscussionEntryRepository extends Repository<Note, Long> {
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

    /** The approval row identifies a grant. The reviewer identifies a request for changes. */
    @NativeQuery("""
            WITH target AS (
                SELECT id,server_id FROM gitlab.issue WHERE id=:workId AND deleted_at IS NULL AND NOT confidential
                UNION ALL SELECT id,server_id FROM gitlab.merge_request WHERE id=:workId AND deleted_at IS NULL)
            SELECT CASE WHEN n.new_path IS NULL AND n.old_path IS NULL THEN 'ISSUE_COMMENT' ELSE 'INLINE_COMMENT' END AS kind,
                n.native_id AS id
            FROM target t JOIN gitlab.note n ON (n.issue_id=t.id OR n.merge_request_id=t.id) AND n.server_id=t.server_id
            WHERE n.body ~ '[^[:space:]]' AND n.native_id=ANY(CASE WHEN n.new_path IS NULL AND n.old_path IS NULL
                THEN CAST(:#{#requested.issueComments()} AS bigint[]) ELSE CAST(:#{#requested.inlineComments()} AS bigint[]) END)
            UNION ALL
            SELECT 'REVIEW_DECISION',a.id FROM target t JOIN gitlab.approval a ON a.merge_request_id=t.id
            WHERE a.id=ANY(CAST(:#{#requested.decisions()} AS bigint[]))
            UNION ALL
            SELECT 'REVIEW_DECISION',u.native_number FROM target t JOIN gitlab.reviewer r ON r.merge_request_id=t.id
                JOIN provider_user u ON u.id=r.user_id AND u.server_id=t.server_id
            WHERE r.state='REQUESTED_CHANGES' AND u.native_number=ANY(CAST(:#{#requested.decisions()} AS bigint[]))
            UNION ALL
            SELECT 'LINKED_ISSUE',i.id FROM target t JOIN gitlab.issue i ON i.server_id=t.server_id
                JOIN gitlab.project place ON place.id=i.project_id AND place.server_id=i.server_id
            JOIN item repository ON repository.workspace_id=:workspaceId AND repository.kind='gitlab.project'
                AND repository.server_id=place.server_id AND repository.native_number=place.native_id
                AND repository.removed_at IS NULL
            WHERE i.id=ANY(CAST(:#{#requested.linkedIssues()} AS bigint[])) AND i.deleted_at IS NULL AND NOT i.confidential
            """)
    List<Row> findPresent(
            @Param("workspaceId") long workspaceId,
            @Param("workId") long workId,
            @Param("requested") Requested requested);
}
