package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.LinkedHashMap;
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

    /** What the reader may read of each repository, one row for each kind; {@code files} is 1 if its files too. */
    public static final String READABLE =
            "unnest(CAST(:repositories AS bigint[]),CAST(:kinds AS text[]),CAST(:files AS bigint[]))"
                    + " AS readable(repository_id,kind,files)";

    /**
     * Names {@code i} the item, {@code root} its repository and {@code readable}. The grants of the reader name only
     * repositories that a connection monitors now, so an item that is still listed after its monitor ended is not here.
     */
    public static final String JOINS = "FROM item i"
            + " JOIN item root ON root.workspace_id=i.workspace_id AND root.id=i.parent_id"
            + " JOIN " + READABLE + " ON readable.repository_id=root.source_id AND readable.kind=i.kind";

    /** A list shows when work was opened, and the reference of an item needs its number. */
    public static final String CONDITIONS = " WHERE i.workspace_id=:workspaceId AND i.listed"
            + " AND i.opened_at IS NOT NULL AND i.reference NOT IN ('#0','!0')";

    /**
     * One row for each piece of work that the reader may open, for a FROM clause: {@code readable_item} with
     * {@code item_id}, {@code kind}, {@code source_id}, {@code parent_id}, {@code source_tool} and {@code files}, which
     * says whether the reader may read the files too. {@link Grants#bind} gives it its parameters.
     */
    public static final String FROM = "(SELECT i.id AS item_id,i.kind,i.source_id,i.parent_id,"
            + "i.source_tool,readable.files=1 AS files " + JOINS + CONDITIONS + ") readable_item";

    private static final Map<Feature, String> KINDS =
            Map.of(Feature.ISSUES, ScmItemEvents.ISSUE.value(), Feature.CHANGES, ScmItemEvents.PULL_REQUEST.value());

    /**
     * What the reader may read, as parameters. It holds only in the transaction that read it: later the reader may have
     * lost access. Without any grant the text gives no row.
     */
    public record Grants(Map<String, Long[]> numbers, Map<String, String[]> words) {
        /** Several connections can read one repository: what any of them gives the reader counts, in one row. */
        public static Grants of(Map<Source, Set<Feature>> features) {
            record Readable(long repository, String kind) {}
            var readable = new LinkedHashMap<Readable, Long>();
            features.forEach((source, granted) -> KINDS.forEach((feature, kind) -> {
                if (granted.contains(feature))
                    readable.merge(
                            new Readable(source.repositoryId(), kind),
                            granted.contains(Feature.FILES) ? 1L : 0L,
                            Math::max);
            }));
            return new Grants(
                    Map.of(
                            "repositories",
                                    readable.keySet().stream()
                                            .map(Readable::repository)
                                            .toArray(Long[]::new),
                            "files", readable.values().toArray(Long[]::new)),
                    Map.of(
                            "kinds",
                            readable.keySet().stream().map(Readable::kind).toArray(String[]::new)));
        }

        /** Sets {@code workspaceId}, {@code repositories}, {@code kinds} and {@code files}. */
        public <T> NativeQuery<T> bind(NativeQuery<T> query, long workspaceId) {
            query.setParameter("workspaceId", workspaceId);
            numbers.forEach((name, value) -> query.setParameter(name, value, Long[].class));
            words.forEach((name, value) -> query.setParameter(name, value, String[].class));
            return query;
        }
    }
}
