package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import org.hibernate.query.NativeQuery;

/**
 * The stored issues, pull requests and merge requests that one reader may open, as text for a native query. Which
 * repositories the reader may read is a part of the text, so no query removes a row afterwards and no count includes
 * one that its list lacks.
 */
public final class ReadableItems {
    private ReadableItems() {}

    /** What the reader may read of each repository, one row for each kind; {@code files} is 1 if its files too. */
    public static final String READABLE = readable("readable");

    /** Names {@code i} the item, {@code w} the work, {@code r} the repository, {@code provider} and {@code readable}. */
    public static final String JOINS = "FROM item i"
            + " JOIN item root ON root.workspace_id=i.workspace_id AND root.id=i.parent_id AND root.kind='"
            + ScmItemEvents.REPOSITORY.value() + "' AND root.parent_id IS NULL AND root.removed_at IS NULL"
            + " AND root.connection_id=i.connection_id AND root.source_tool=i.source_tool"
            + " JOIN repository r ON r.id=root.source_id"
            + " JOIN identity_provider_view provider ON provider.id=r.provider_id AND provider.type=i.source_tool"
            + " JOIN issue w ON w.id=i.source_id AND w.provider_id=r.provider_id AND w.repository_id=r.id"
            + " JOIN " + READABLE + " ON readable.connection_id=i.connection_id AND readable.repository_id=r.id"
            + " AND readable.kind=i.kind";

    /** What the reference of an item asks too, so that every counted item can be shown. */
    public static final String CONDITIONS = " WHERE i.workspace_id=:workspaceId AND i.removed_at IS NULL"
            + " AND w.deleted_at IS NULL AND w.number>0 AND w.created_at IS NOT NULL"
            + " AND NOT w.hidden_as_confidential AND NOT w.authored_text_erased"
            + " AND ((i.kind='" + ScmItemEvents.ISSUE.value() + "' AND w.issue_type='ISSUE') OR (i.kind='"
            + ScmItemEvents.PULL_REQUEST.value() + "' AND w.issue_type='PULL_REQUEST'))"
            + " AND EXISTS (SELECT 1 FROM " + ScmItemQueryRepository.ACTIVE_MONITORS
            + " monitor WHERE monitor.workspace_id=i.workspace_id AND monitor.connection_id=i.connection_id"
            + " AND monitor.provider_id=r.provider_id AND monitor.native_id=r.native_id"
            + " AND monitor.name_with_owner=r.name_with_owner)";

    /**
     * Two connections can import the same work, each with its own item. The reader sees it once, through the first item
     * that they may open: its connection alone says what they may read of it. This holds before any filter.
     */
    public static final String ONCE = " AND NOT EXISTS (SELECT 1 FROM item twin"
            + " JOIN item twin_root ON twin_root.workspace_id=twin.workspace_id AND twin_root.id=twin.parent_id"
            + " AND twin_root.kind='" + ScmItemEvents.REPOSITORY.value() + "' AND twin_root.source_id=r.id"
            + " AND twin_root.parent_id IS NULL AND twin_root.removed_at IS NULL"
            + " AND twin_root.connection_id=twin.connection_id AND twin_root.source_tool=twin.source_tool"
            + " JOIN " + readable("open") + " ON open.connection_id=twin.connection_id AND open.repository_id=r.id"
            + " AND open.kind=twin.kind"
            + " WHERE twin.workspace_id=i.workspace_id AND twin.source_tool=i.source_tool AND twin.kind=i.kind"
            + " AND twin.source_id=i.source_id AND twin.id<i.id AND twin.removed_at IS NULL"
            + " AND EXISTS (SELECT 1 FROM " + ScmItemQueryRepository.ACTIVE_MONITORS
            + " monitor WHERE monitor.workspace_id=twin.workspace_id AND monitor.connection_id=twin.connection_id"
            + " AND monitor.provider_id=r.provider_id AND monitor.native_id=r.native_id"
            + " AND monitor.name_with_owner=r.name_with_owner))";

    /**
     * One row for each piece of work that the reader may open, for a FROM clause: {@code readable_item} with
     * {@code item_id}, {@code kind}, {@code source_id}, {@code parent_id}, {@code connection_id}, {@code source_tool} and
     * {@code files}, which says whether the reader may read the files too. {@link Grants#bind} gives it its parameters.
     */
    public static final String FROM = "(SELECT i.id AS item_id,i.kind,i.source_id,i.parent_id,i.connection_id,"
            + "i.source_tool,readable.files=1 AS files " + JOINS + CONDITIONS + ONCE + ") readable_item";

    private static String readable(String name) {
        return "unnest(CAST(:connections AS bigint[]),CAST(:repositories AS bigint[]),CAST(:kinds AS text[]),"
                + "CAST(:files AS bigint[])) AS " + name + "(connection_id,repository_id,kind,files)";
    }

    private static final Map<Feature, String> KINDS =
            Map.of(Feature.ISSUES, ScmItemEvents.ISSUE.value(), Feature.CHANGES, ScmItemEvents.PULL_REQUEST.value());

    /**
     * What the reader may read, as parameters. It holds only in the transaction that read it: later the reader may have
     * lost access. Without any grant the text gives no row.
     */
    public record Grants(Map<String, Long[]> numbers, Map<String, String[]> words) {
        public static Grants of(Map<Source, Set<Feature>> features) {
            var connections = new ArrayList<Long>();
            var repositories = new ArrayList<Long>();
            var kinds = new ArrayList<String>();
            var files = new ArrayList<Long>();
            features.forEach((source, granted) -> KINDS.forEach((feature, kind) -> {
                if (!granted.contains(feature)) return;
                connections.add(source.connectionId());
                repositories.add(source.repositoryId());
                kinds.add(kind);
                files.add(granted.contains(Feature.FILES) ? 1L : 0L);
            }));
            return new Grants(
                    Map.of(
                            "connections", connections.toArray(Long[]::new),
                            "repositories", repositories.toArray(Long[]::new),
                            "files", files.toArray(Long[]::new)),
                    Map.of("kinds", kinds.toArray(String[]::new)));
        }

        /** Sets {@code workspaceId}, {@code connections}, {@code repositories}, {@code kinds} and {@code files}. */
        public <T> NativeQuery<T> bind(NativeQuery<T> query, long workspaceId) {
            query.setParameter("workspaceId", workspaceId);
            numbers.forEach((name, value) -> query.setParameter(name, value, Long[].class));
            words.forEach((name, value) -> query.setParameter(name, value, String[].class));
            return query;
        }
    }
}
