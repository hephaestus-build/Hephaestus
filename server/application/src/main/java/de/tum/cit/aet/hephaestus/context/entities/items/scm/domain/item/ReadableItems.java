package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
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

    private static final String WORK_ITEMS = """
            item i JOIN public.scm_work_row w ON w.kind=i.kind AND w.server_id=i.server_id
             AND w.native_id=i.native_number AND w.visible AND NOT w.authored_text_erased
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
                UNION ALL
                SELECT p.user_id,p.role,p.since FROM public.scm_work_participant p
                WHERE p.kind=w.kind AND p.work_id=w.id AND (p.role<>'REVIEWED' OR p.user_id IS DISTINCT FROM w.author_id)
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
