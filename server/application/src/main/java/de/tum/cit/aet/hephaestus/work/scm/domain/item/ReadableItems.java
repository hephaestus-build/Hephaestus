package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.hibernate.query.NativeQuery;

/**
 * The listed issues, pull requests and merge requests that one reader may open, as text for a native query. Which
 * repositories the reader may read is a part of the text, so no query removes a row afterwards and no count includes
 * one that its list lacks.
 */
public final class ReadableItems {
    private ReadableItems() {}

    /**
     * What the reader may read of each repository, in one row: 0 is nothing, 1 is the work and 2 is its files too. With one
     * row for each kind, the database underestimates the join on the kind, and compares each item with each repository.
     */
    public static final String READABLE =
            "unnest(CAST(:repositories AS bigint[]),CAST(:issues AS bigint[]),CAST(:changes AS bigint[]))"
                    + " AS readable(repository_id,issues,changes)";

    private static final String GRANTED = "(CASE i.kind WHEN '" + ScmItemEvents.ISSUE.value()
            + "' THEN readable.issues WHEN '" + ScmItemEvents.PULL_REQUEST.value() + "' THEN readable.changes END)";

    /** Whether the reader may read the files of the item {@code i} too. */
    public static final String FILES = GRANTED + "=2";

    /**
     * Names {@code i} the item, {@code root} its repository and {@code readable}. The grants of the reader name only
     * repositories that a connection monitors now, so an item that is still listed after its monitor ended is not here.
     */
    public static final String JOINS = "FROM item i"
            + " JOIN item root ON root.workspace_id=i.workspace_id AND root.id=i.parent_id"
            + " JOIN " + READABLE + " ON readable.repository_id=root.source_id AND " + GRANTED + ">0";

    /** A list shows when work was opened, and the reference of an item needs its number. */
    public static final String CONDITIONS = " WHERE i.workspace_id=:workspaceId AND i.listed"
            + " AND i.opened_at IS NOT NULL AND i.reference NOT IN ('#0','!0')";

    /**
     * One row for each piece of work that the reader may open, for a FROM clause: {@code readable_item} with
     * {@code item_id}, {@code kind}, {@code source_id}, {@code parent_id}, {@code source_tool} and {@code files}, which
     * says whether the reader may read the files too. {@link Grants#bind} gives it its parameters.
     */
    public static final String FROM = "(SELECT i.id AS item_id,i.kind,i.source_id,i.parent_id," + "i.source_tool,"
            + FILES + " AS files " + JOINS + CONDITIONS + ") readable_item";

    /**
     * What the reader may read, as parameters. It holds only in the transaction that read it: later the reader may have
     * lost access. Without any grant the text gives no row.
     */
    public record Grants(Map<String, Long[]> numbers) {
        /** Several connections can read one repository: what any of them gives the reader counts, in one row. */
        public static Grants of(Map<Source, Set<Feature>> features) {
            var issues = new TreeMap<Long, Long>();
            var changes = new TreeMap<Long, Long>();
            features.forEach((source, granted) -> {
                long read = granted.contains(Feature.FILES) ? 2 : 1;
                issues.merge(source.repositoryId(), granted.contains(Feature.ISSUES) ? read : 0, Math::max);
                changes.merge(source.repositoryId(), granted.contains(Feature.CHANGES) ? read : 0, Math::max);
            });
            return new Grants(Map.of(
                    "repositories", issues.keySet().toArray(Long[]::new),
                    "issues", issues.values().toArray(Long[]::new),
                    "changes", changes.values().toArray(Long[]::new)));
        }

        /** Sets {@code workspaceId}, {@code repositories}, {@code issues} and {@code changes}. */
        public <T> NativeQuery<T> bind(NativeQuery<T> query, long workspaceId) {
            query.setParameter("workspaceId", workspaceId);
            numbers.forEach((name, value) -> query.setParameter(name, value, Long[].class));
            return query;
        }
    }
}
