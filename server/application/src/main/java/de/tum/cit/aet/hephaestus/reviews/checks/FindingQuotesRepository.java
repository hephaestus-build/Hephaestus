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
     */
    record Source(
            UUID version,
            @Nullable Long item,
            boolean read,
            @Nullable Long connection,
            @Nullable String quote) {}

    /**
     * For each version that exists: its item, its evidence, the evidence of the answers that it explains, and the
     * documents that it is based on. The caller has bound the workspace.
     */
    Map<UUID, List<Source>> sources(long workspace, Collection<UUID> versions) {
        return jdbc
                .sql("""
                SELECT v.id,f.item_id,false AS read,NULL::bigint AS connection_id,NULL AS quote
                FROM reviews.finding_version v
                JOIN reviews.finding f ON f.id=v.finding_id AND f.workspace_id=v.workspace_id
                WHERE v.workspace_id=:workspace AND v.id IN (:versions)
                UNION ALL
                SELECT e.finding_version_id,e.item_id,true,e.connection_id,e.quote FROM reviews.evidence e
                WHERE e.workspace_id=:workspace AND e.finding_version_id IN (:versions)
                UNION ALL
                SELECT l.finding_version_id,e.item_id,true,e.connection_id,e.quote FROM reviews.check_finding l
                JOIN reviews.evidence e ON e.check_id=l.check_id AND e.workspace_id=l.workspace_id
                WHERE l.workspace_id=:workspace AND l.finding_version_id IN (:versions)
                UNION ALL
                SELECT b.finding_version_id,b.item_id,true,b.connection_id,b.quote FROM reviews.finding_basis b
                WHERE b.workspace_id=:workspace AND b.finding_version_id IN (:versions)
                  AND b.learning_entry_id IS NULL
                """)
                .param("workspace", workspace)
                .param("versions", versions)
                .query((row, _) -> new Source(
                        row.getObject(1, UUID.class),
                        row.getObject(2, Long.class),
                        row.getBoolean(3),
                        row.getObject(4, Long.class),
                        row.getString(5)))
                .list()
                .stream()
                .collect(groupingBy(Source::version));
    }
}
