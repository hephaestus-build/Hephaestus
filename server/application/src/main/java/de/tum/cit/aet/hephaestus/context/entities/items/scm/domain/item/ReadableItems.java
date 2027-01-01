package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.access.spi.RepositoryReadAccess.Source;
import java.util.Map;
import java.util.Set;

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

    private static final String PERMISSION =
            "(CASE WHEN i.kind IN ('github.issue','gitlab.work_item') THEN place.issues ELSE place.changes END)";

    public static final String FILES = PERMISSION + "=2";

    /** A condition of one branch is a part of {@code hidden}: see {@link ScmItemQueryRepository#WORK}. */
    private static final String WORK = """
            (SELECT w.id,w.server_id,w.native_id,'github.issue' AS kind,w.repository_id,w.author_id,
                w.title,'#'||w.number AS reference,w.created_at,coalesce(w.updated_at,w.created_at) AS changed_at,
                CASE WHEN w.state='CLOSED' THEN w.closed_at END AS closed_at,
                CASE WHEN w.state='CLOSED' THEN 'closed'
                     WHEN w.comments_count<=(SELECT count(*) FROM github.comment c WHERE c.issue_id=w.id AND c.author_id=w.author_id)
                         THEN 'no_reply' WHEN w.state IS NOT NULL THEN 'open' END AS status,CAST(NULL AS text) AS checks,
                w.deleted_at IS NOT NULL OR w.authored_text_erased AS hidden
             FROM github.issue w
             UNION ALL
             SELECT w.id,w.server_id,w.native_id,'github.pull_request',w.repository_id,w.author_id,
                w.title,'#'||w.number,w.created_at,coalesce(w.updated_at,w.created_at),
                CASE WHEN w.state='MERGED' OR w.merged THEN w.merged_at WHEN w.state='CLOSED' THEN w.closed_at END,
                CASE WHEN w.state='MERGED' OR w.merged THEN 'merged' WHEN w.state='CLOSED' THEN 'closed'
                     WHEN w.state IS NULL THEN NULL WHEN w.draft THEN 'draft'
                     WHEN w.review_decision='CHANGES_REQUESTED' THEN 'changes'
                     WHEN EXISTS(SELECT FROM github.requested_reviewer q WHERE q.pull_request_id=w.id)
                       OR EXISTS(SELECT FROM github.requested_team q WHERE q.pull_request_id=w.id) THEN 'review'
                     WHEN w.review_decision='APPROVED' THEN 'merge' ELSE 'open' END,
                CAST(CASE WHEN w.checks_sha=w.head_sha THEN w.checks_state END AS text),
                w.deleted_at IS NOT NULL OR w.authored_text_erased
             FROM github.pull_request w
             UNION ALL
             SELECT w.id,w.server_id,w.native_id,'gitlab.work_item',w.project_id,w.author_id,
                w.title,'#'||w.iid,w.created_at,coalesce(w.updated_at,w.created_at),
                CASE WHEN w.state='closed' THEN w.closed_at END,
                CASE WHEN w.state='closed' THEN 'closed'
                     WHEN w.user_notes_count<=(SELECT count(*) FROM gitlab.note n WHERE n.issue_id=w.id AND n.author_id=w.author_id)
                         THEN 'no_reply' WHEN w.state IS NOT NULL THEN 'open' END,NULL,
                w.deleted_at IS NOT NULL OR w.authored_text_erased OR w.confidential
             FROM gitlab.issue w
             UNION ALL
             SELECT w.id,w.server_id,w.native_id,'gitlab.merge_request',w.project_id,w.author_id,
                w.title,'!'||w.iid,w.created_at,coalesce(w.updated_at,w.created_at),
                CASE WHEN w.state='merged' THEN w.merged_at WHEN w.state='closed' THEN w.closed_at END,
                CASE WHEN w.state='merged' THEN 'merged' WHEN w.state='closed' THEN 'closed'
                     WHEN w.state IS NULL THEN NULL WHEN w.draft THEN 'draft'
                     WHEN w.detailed_merge_status='requested_changes' OR w.changes_requested THEN 'changes'
                     WHEN EXISTS(SELECT FROM gitlab.reviewer q WHERE q.merge_request_id=w.id
                              AND (q.state IS NULL OR q.state IN ('UNREVIEWED','REVIEW_STARTED'))) THEN 'review'
                     WHEN w.approved THEN 'merge' ELSE 'open' END,
                CASE WHEN w.head_pipeline_sha=w.head_sha AND w.head_pipeline_status='failed' THEN 'FAILURE' END,
                w.deleted_at IS NOT NULL OR w.authored_text_erased
             FROM gitlab.merge_request w)
            """;

    private static final String WORK_ITEMS = "item i JOIN " + WORK + """
             w ON w.kind=i.kind AND w.server_id=i.server_id AND w.native_id=i.native_number AND NOT w.hidden
            """;

    public static final String NATIVE_WORK = " FROM " + WORK_ITEMS;

    /**
     * Each repository that the reader may read, once for each connection that gives it. {@code sole} says that only one
     * connection gives it, so that the copies of its items need no comparison.
     */
    public static final String REPOSITORIES = """
            (SELECT repository.id,repository.path,repository.server_id,root.id AS item_id,root.kind,root.source_tool,
                readable.connection_id,readable.issues,readable.changes,actor.connection_id AS actor_id,count(*) OVER (PARTITION BY root.id)=1 AS sole
             FROM\s""" + READABLE + """
             JOIN connection active ON active.workspace_id=:workspaceId AND active.id=readable.connection_id AND active.state='ACTIVE'
             JOIN\s""" + ScmItemQueryRepository.PLACES + """
             repository ON repository.id=readable.repository_id AND repository.server_id=active.server_id
             JOIN item root ON root.workspace_id=:workspaceId AND root.server_id=repository.server_id
                AND root.kind=repository.kind AND root.native_number=repository.native_id AND root.removed_at IS NULL
             JOIN item_connection held ON held.workspace_id=root.workspace_id AND held.item_id=root.id
                AND held.connection_id=active.id
             LEFT JOIN root_actor actor ON actor.acting AND actor.workspace_id=root.workspace_id AND actor.item_id=root.id
            ) place
            """;

    /** The work of every repository: {@link #CONDITIONS} ties it to {@link #REPOSITORIES}. */
    public static final String ITEMS = WORK_ITEMS;

    public static final String JOINS = " FROM " + REPOSITORIES + " CROSS JOIN " + ITEMS;

    // The condition selects one copy before a page or a count: files must be readable on this very connection.
    public static final String CONDITIONS = " " + """
            WHERE i.workspace_id=:workspaceId AND i.removed_at IS NULL AND w.title IS NOT NULL
               AND w.created_at IS NOT NULL AND w.reference NOT IN ('#0','!0')
               AND w.repository_id=place.id AND w.server_id=place.server_id AND\s""" + PERMISSION + """
            >0
               AND (SELECT held.parent_item_id=place.item_id FROM item_connection held WHERE held.workspace_id=i.workspace_id
                    AND held.item_id=i.id AND held.connection_id=place.connection_id)
               AND (place.sole OR place.connection_id=(
                SELECT c.connection_id
                FROM item_connection c JOIN connection active ON active.workspace_id=c.workspace_id AND active.id=c.connection_id
                  AND active.state='ACTIVE' AND active.server_id=i.server_id
                JOIN\s""" + READABLE + """
                 ON readable.connection_id=c.connection_id AND readable.repository_id=place.id
                WHERE c.workspace_id=i.workspace_id AND c.item_id=i.id AND c.parent_item_id=place.item_id
                  AND CASE WHEN i.kind IN ('github.issue','gitlab.work_item') THEN readable.issues ELSE readable.changes END>0
                ORDER BY (c.connection_id=place.actor_id) DESC NULLS LAST,c.connection_id LIMIT 1
               ))
            """;

    public static final String FROM =
            "(SELECT i.id AS item_id,i.kind,w.id AS work_id,place.item_id AS repository_item_id,"
                    + "place.connection_id,i.source_tool," + FILES + " AS files " + JOINS + CONDITIONS
                    + ") readable_item";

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
    }
}
