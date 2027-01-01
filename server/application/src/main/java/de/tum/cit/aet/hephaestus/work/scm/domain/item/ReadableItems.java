package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.Map;
import java.util.Set;
import org.hibernate.query.NativeQuery;

/**
 * The listed issues, pull requests and merge requests that one reader may open, as text for a native query. Which
 * repositories the reader may read is a part of the text, so no query removes a row afterwards and no count includes
 * one that its list lacks.
 */
public final class ReadableItems {
    private ReadableItems() {}

    public static final String READABLE =
            "unnest(CAST(:connections AS bigint[]),CAST(:repositories AS bigint[]),CAST(:issues AS bigint[]),CAST(:changes AS bigint[]))"
                    + " AS readable(connection_id,repository_id,issues,changes)";

    public static final String FILES = "selected.permission=2";

    private static final String WORK = """
            (SELECT w.id,w.provider_id,w.native_id,'github.issue' AS kind,w.repository_id,w.author_id,
                w.title,'#'||w.number AS reference,w.created_at,coalesce(w.updated_at,w.created_at) AS changed_at,
                CASE WHEN w.state='CLOSED' THEN w.closed_at END AS closed_at,
                CASE WHEN w.state='CLOSED' THEN 'closed'
                     WHEN w.comments_count<=(SELECT count(*) FROM github.comment c WHERE c.issue_id=w.id AND c.author_id=w.author_id)
                         THEN 'no_reply' WHEN w.state IS NOT NULL THEN 'open' END AS status,CAST(NULL AS text) AS checks
             FROM github.issue w WHERE w.deleted_at IS NULL AND NOT w.authored_text_erased
             UNION ALL
             SELECT w.id,w.provider_id,w.native_id,'github.pull_request',w.repository_id,w.author_id,
                w.title,'#'||w.number,w.created_at,coalesce(w.updated_at,w.created_at),
                CASE WHEN w.state='MERGED' OR w.merged THEN w.merged_at WHEN w.state='CLOSED' THEN w.closed_at END,
                CASE WHEN w.state='MERGED' OR w.merged THEN 'merged' WHEN w.state='CLOSED' THEN 'closed'
                     WHEN w.state IS NULL THEN NULL WHEN w.draft THEN 'draft'
                     WHEN w.review_decision='CHANGES_REQUESTED' THEN 'changes'
                     WHEN EXISTS(SELECT FROM github.requested_reviewer q WHERE q.pull_request_id=w.id)
                       OR EXISTS(SELECT FROM github.requested_team q WHERE q.pull_request_id=w.id) THEN 'review'
                     WHEN w.review_decision='APPROVED' THEN 'merge' ELSE 'open' END,
                CASE WHEN w.checks_sha=w.head_sha THEN w.checks_state END
             FROM github.pull_request w WHERE w.deleted_at IS NULL AND NOT w.authored_text_erased
             UNION ALL
             SELECT w.id,w.provider_id,w.native_id,'gitlab.work_item',w.project_id,w.author_id,
                w.title,'#'||w.iid,w.created_at,coalesce(w.updated_at,w.created_at),
                CASE WHEN w.state='closed' THEN w.closed_at END,
                CASE WHEN w.state='closed' THEN 'closed'
                     WHEN w.user_notes_count<=(SELECT count(*) FROM gitlab.note n WHERE n.issue_id=w.id AND n.author_id=w.author_id)
                         THEN 'no_reply' WHEN w.state IS NOT NULL THEN 'open' END,NULL
             FROM gitlab.issue w WHERE w.deleted_at IS NULL AND NOT w.authored_text_erased AND NOT w.confidential
             UNION ALL
             SELECT w.id,w.provider_id,w.native_id,'gitlab.merge_request',w.project_id,w.author_id,
                w.title,'!'||w.iid,w.created_at,coalesce(w.updated_at,w.created_at),
                CASE WHEN w.state='merged' THEN w.merged_at WHEN w.state='closed' THEN w.closed_at END,
                CASE WHEN w.state='merged' THEN 'merged' WHEN w.state='closed' THEN 'closed'
                     WHEN w.state IS NULL THEN NULL WHEN w.draft THEN 'draft'
                     WHEN w.detailed_merge_status='requested_changes' OR w.changes_requested THEN 'changes'
                     WHEN EXISTS(SELECT FROM gitlab.reviewer q WHERE q.merge_request_id=w.id
                              AND (q.state IS NULL OR q.state IN ('UNREVIEWED','REVIEW_STARTED'))) THEN 'review'
                     WHEN w.approved THEN 'merge' ELSE 'open' END,
                CASE WHEN w.head_pipeline_sha=w.head_sha AND w.head_pipeline_status='failed' THEN 'FAILURE' END
             FROM gitlab.merge_request w WHERE w.deleted_at IS NULL AND NOT w.authored_text_erased)
            """;

    public static final String NATIVE_WORK = " FROM item i JOIN " + WORK + """
             w ON w.kind=i.kind AND w.provider_id=i.server_id AND CAST(w.native_id AS text)=i.native_id
            """;

    // Select the copy before asking for a page or count. Files must be readable on this very connection.
    public static final String JOINS = NATIVE_WORK + " JOIN " + ScmItemQueryRepository.PLACES + """
             place ON place.id=w.repository_id AND place.provider_id=w.provider_id
            JOIN item root ON root.server_id=i.server_id AND root.workspace_id=i.workspace_id AND root.kind=place.kind
                AND root.native_id=CAST(place.native_id AS text) AND root.removed_at IS NULL
            JOIN LATERAL (
                SELECT c.connection_id,CASE WHEN i.kind IN ('github.issue','gitlab.work_item')
                    THEN readable.issues ELSE readable.changes END AS permission
                FROM item_connection c JOIN connection active ON active.workspace_id=c.workspace_id AND active.id=c.connection_id
                  AND active.state='ACTIVE' AND active.server_id=i.server_id
                JOIN\s""" + READABLE + """
                 ON readable.connection_id=c.connection_id AND readable.repository_id=place.id
                WHERE c.workspace_id=i.workspace_id AND c.item_id=i.id AND c.parent_item_id=root.id
                  AND CASE WHEN i.kind IN ('github.issue','gitlab.work_item') THEN readable.issues ELSE readable.changes END>0
                ORDER BY (c.connection_id=i.acting_connection_id) DESC NULLS LAST,active.created_at,c.connection_id LIMIT 1
            ) selected ON true
            """;

    public static final String CONDITIONS = """
             WHERE i.workspace_id=:workspaceId AND i.removed_at IS NULL AND w.title IS NOT NULL
               AND w.created_at IS NOT NULL AND w.reference NOT IN ('#0','!0')
            """;

    public static final String FROM = "(SELECT i.id AS item_id,i.kind,w.id AS work_id,root.id AS repository_item_id,"
            + "selected.connection_id,i.source_tool," + FILES + " AS files " + JOINS + CONDITIONS + ") readable_item";

    public static final String PARTICIPANTS = """
            LATERAL (
                SELECT w.author_id AS user_id,'AUTHOR' AS role,CAST(NULL AS timestamptz) AS since WHERE w.author_id IS NOT NULL
                UNION ALL SELECT user_id,'ASSIGNEE',NULL FROM github.issue_assignee WHERE w.kind='github.issue' AND issue_id=w.id
                UNION ALL SELECT user_id,'ASSIGNEE',NULL FROM github.pull_request_assignee WHERE w.kind='github.pull_request' AND pull_request_id=w.id
                UNION ALL SELECT user_id,'ASSIGNEE',NULL FROM gitlab.issue_assignee WHERE w.kind='gitlab.work_item' AND issue_id=w.id
                UNION ALL SELECT user_id,'ASSIGNEE',NULL FROM gitlab.merge_request_assignee WHERE w.kind='gitlab.merge_request' AND merge_request_id=w.id
                UNION ALL SELECT user_id,'REQUESTED',requested_at FROM github.requested_reviewer WHERE w.kind='github.pull_request' AND pull_request_id=w.id
                UNION ALL SELECT author_id,'REVIEWED',submitted_at FROM github.review
                    WHERE w.kind='github.pull_request' AND pull_request_id=w.id AND author_id IS NOT NULL
                      AND author_id IS DISTINCT FROM w.author_id AND state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED','DISMISSED')
                UNION ALL SELECT user_id,CASE WHEN pending THEN 'REQUESTED' ELSE 'REVIEWER' END,
                         CASE WHEN pending THEN requested_at END FROM gitlab.reviewer
                    CROSS JOIN LATERAL (SELECT state IS NULL OR state IN ('UNREVIEWED','REVIEW_STARTED') AS pending) q
                    WHERE w.kind='gitlab.merge_request' AND merge_request_id=w.id
                UNION ALL SELECT user_id,'REVIEWED',max(at) FROM (
                    SELECT user_id,approved_at AS at FROM gitlab.approval WHERE merge_request_id=w.id AND withdrawn_at IS NULL
                    UNION ALL SELECT user_id,state_changed_at FROM gitlab.reviewer WHERE merge_request_id=w.id AND state='REQUESTED_CHANGES'
                ) decisions WHERE w.kind='gitlab.merge_request' AND user_id IS DISTINCT FROM w.author_id GROUP BY user_id
            )
            """;

    /**
     * What the reader may read, as parameters. It holds only in the transaction that read it: later the reader may have
     * lost access. Without any grant the text gives no row.
     */
    public record Grants(Map<String, Long[]> numbers) {
        public static Grants of(Map<Source, Set<Feature>> features) {
            var grants = features.entrySet().stream().toList();
            return new Grants(Map.of(
                    "connections",
                            grants.stream()
                                    .map(entry -> entry.getKey().connectionId())
                                    .toArray(Long[]::new),
                    "repositories",
                            grants.stream()
                                    .map(entry -> entry.getKey().repositoryId())
                                    .toArray(Long[]::new),
                    "issues",
                            grants.stream()
                                    .map(entry -> level(entry.getValue(), Feature.ISSUES))
                                    .toArray(Long[]::new),
                    "changes",
                            grants.stream()
                                    .map(entry -> level(entry.getValue(), Feature.CHANGES))
                                    .toArray(Long[]::new)));
        }

        private static long level(Set<Feature> grants, Feature feature) {
            if (!grants.contains(feature)) return 0L;
            return grants.contains(Feature.FILES) ? 2L : 1L;
        }

        /** Sets {@code workspaceId}, {@code repositories}, {@code issues} and {@code changes}. */
        public <T> NativeQuery<T> bind(NativeQuery<T> query, long workspaceId) {
            query.setParameter("workspaceId", workspaceId);
            numbers.forEach((name, value) -> query.setParameter(name, value, Long[].class));
            return query;
        }
    }
}
