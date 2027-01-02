package de.tum.cit.aet.hephaestus.reviews.checks;

import static java.util.stream.Collectors.groupingBy;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The sources whose words a text about a Finding can repeat. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class FindingQuotesRepository {
    private final JdbcClient jdbc;

    /**
     * @param item null when the source is gone
     * @param read whether a tool gave these words. False for the item that the Finding is about
     * @param connection the connection that gave them, null for submitted work and when the connection is gone
     * @param quote null for the item that the Finding is about, for a search, and for erased words
     * @param lost whether there was a quote and nobody knows its words any more
     */
    record Source(
            UUID version,
            @Nullable Long item,
            boolean read,
            @Nullable Long connection,
            @Nullable String quote,
            boolean lost) {}

    /** Words that some review read in an item. */
    record Read(long item, @Nullable Long connection, String quote) {}

    /**
     * For each version that exists: its item, its evidence, the evidence of the answers that it explains, and the
     * documents that it is based on. A Finding that is resolved or withdrawn keeps the words of its last active version,
     * so it keeps the sources of that version too. The caller has bound the workspace.
     */
    Map<UUID, List<Source>> sources(long workspace, Collection<UUID> versions) {
        return jdbc
                .sql("""
                WITH said AS (
                  SELECT v.id,v.finding_id,v.number FROM reviews.finding_version v
                  WHERE v.workspace_id=:workspace AND v.id IN (:versions)
                ), based AS (
                  SELECT said.id,said.id AS on_id FROM said
                  UNION
                  SELECT said.id,active.id FROM said JOIN LATERAL (
                    SELECT n.id FROM reviews.finding_version n
                    WHERE n.workspace_id=:workspace AND n.finding_id=said.finding_id AND n.number<=said.number
                      AND n.state='ACTIVE'
                    ORDER BY n.number DESC LIMIT 1) active ON true
                )
                SELECT said.id,f.item_id,false AS read,NULL::bigint AS connection_id,NULL AS quote,false AS lost
                FROM said JOIN reviews.finding f ON f.id=said.finding_id AND f.workspace_id=:workspace
                UNION ALL
                SELECT based.id,e.item_id,true,e.connection_id,e.quote,e.quoted AND e.quote IS NULL FROM based
                JOIN reviews.evidence e ON e.finding_version_id=based.on_id AND e.workspace_id=:workspace
                UNION ALL
                SELECT based.id,e.item_id,true,e.connection_id,e.quote,e.quoted AND e.quote IS NULL FROM based
                JOIN reviews.check_finding l ON l.finding_version_id=based.on_id AND l.workspace_id=:workspace
                JOIN reviews.evidence e ON e.check_id=l.check_id AND e.workspace_id=l.workspace_id
                UNION ALL
                SELECT based.id,b.item_id,true,b.connection_id,b.quote,b.quote IS NULL FROM based
                JOIN reviews.finding_basis b ON b.finding_version_id=based.on_id AND b.workspace_id=:workspace
                WHERE b.learning_entry_id IS NULL
                """)
                .param("workspace", workspace)
                .param("versions", versions)
                .query((row, _) -> new Source(
                        row.getObject(1, UUID.class),
                        row.getObject(2, Long.class),
                        row.getBoolean(3),
                        row.getObject(4, Long.class),
                        row.getString(5),
                        row.getBoolean(6)))
                .list()
                .stream()
                .collect(groupingBy(Source::version));
    }

    /** What the reviews quoted from these items, whatever it was for. */
    Map<Long, List<Read>> quoted(long workspace, Collection<Long> items) {
        return jdbc
                .sql("""
                SELECT DISTINCT e.item_id,e.connection_id,e.quote FROM reviews.evidence e
                WHERE e.workspace_id=:workspace AND e.item_id IN (:items) AND e.quote IS NOT NULL
                """)
                .param("workspace", workspace)
                .param("items", items)
                .query((row, _) -> new Read(row.getLong(1), row.getObject(2, Long.class), row.getString(3)))
                .list()
                .stream()
                .collect(groupingBy(Read::item));
    }
}
