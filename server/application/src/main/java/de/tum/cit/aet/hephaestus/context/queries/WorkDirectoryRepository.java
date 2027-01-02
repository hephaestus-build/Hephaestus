package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface WorkDirectoryRepository extends Repository<Item, Long> {

    @SuppressWarnings("ArrayRecordComponent") // The query returns parallel PostgreSQL arrays. Rows are never compared.
    record Candidate(
            long workspaceId,
            long id,
            String kind,
            @Nullable String sourceTool,
            Long[] connections,
            @Nullable Long[] parents,
            @Nullable UUID version,
            @Nullable Instant capturedAt,
            @Nullable String title) {
        ItemRef ref() {
            return new ItemRef(workspaceId, id, new ItemKind(kind), connections.length == 1 ? connections[0] : null);
        }

        Optional<Candidate> through(@Nullable Long connection) {
            if (connection == null) return sourceTool == null ? Optional.of(this) : Optional.empty();
            if (sourceTool == null) return Optional.empty();
            return selected(connection.toString())
                    .map(ref -> new Candidate(
                            workspaceId,
                            id,
                            kind,
                            sourceTool,
                            new Long[] {connection},
                            new Long[] {parent(ref)},
                            version,
                            capturedAt,
                            title));
        }

        Optional<ItemRef> selected(String sourceKey) {
            for (long connection : connections) {
                if (Long.toString(connection).equals(sourceKey)) {
                    return Optional.of(new ItemRef(workspaceId, id, new ItemKind(kind), connection));
                }
            }
            return Optional.empty();
        }

        @Nullable
        Long parent(ItemRef selected) {
            for (int i = 0; i < connections.length; i++) {
                if (connections[i].equals(selected.connectionId())) return parents[i];
            }
            return null;
        }
    }

    // Only the sender's latest live version. A different sender's title, time and sequence stay private.
    String CANDIDATES = """
        SELECT i.workspace_id,i.id,i.kind,i.source_tool,
               coalesce(own.connections,CAST(ARRAY[] AS bigint[])) AS connections,
               coalesce(own.parents,CAST(ARRAY[] AS bigint[])) AS parents,
               sent.id AS version,sent.captured_at,sent.title
        FROM item i LEFT JOIN LATERAL (
            SELECT array_agg(c.connection_id ORDER BY c.connection_id) AS connections,
                   array_agg(c.parent_item_id ORDER BY c.connection_id) AS parents
            FROM item_connection c JOIN connection active
                ON (active.workspace_id,active.id)=(c.workspace_id,c.connection_id)
            WHERE c.workspace_id=i.workspace_id AND c.item_id=i.id AND active.state='ACTIVE'
        ) own ON true
        LEFT JOIN LATERAL (
            SELECT v.id,v.captured_at,v.title
            FROM captured_work w JOIN captured_version v ON v.workspace_id=w.workspace_id AND v.work_id=w.id
            WHERE i.submission_id IS NOT NULL AND w.workspace_id=i.workspace_id
                AND w.kind=i.kind AND w.id=i.submission_id AND v.account_id=:accountId
                AND v.expires_at>clock_timestamp()
            ORDER BY v.sequence_number DESC LIMIT 1
        ) sent ON true
        WHERE i.workspace_id=:workspaceId AND i.removed_at IS NULL
          AND (own.connections IS NOT NULL OR sent.id IS NOT NULL)
        """;

    /** @param tool the stored code of a tool, or null for every tool; a submission stores none and passes */
    @NativeQuery(CANDIDATES + """
        AND i.id<:before AND (CAST(:tool AS text) IS NULL OR i.source_tool IS NULL OR i.source_tool=:tool)
        AND (CAST(:kind AS text) IS NULL OR i.kind=:kind) ORDER BY i.id DESC LIMIT :batch
        """)
    List<Candidate> page(
            long workspaceId, long accountId, long before, @Nullable String tool, @Nullable String kind, int batch);

    @NativeQuery(CANDIDATES + " AND i.id=ANY(CAST(:ids AS bigint[]))")
    List<Candidate> current(long workspaceId, long accountId, Long[] ids);

    @NativeQuery(CANDIDATES + " AND i.id=:itemId")
    Optional<Candidate> item(long workspaceId, long accountId, long itemId);

    @NativeQuery(CANDIDATES + """
        AND :parentId=ANY(own.parents) AND i.id<:before
        ORDER BY i.id DESC LIMIT :batch
        """)
    List<Candidate> children(long workspaceId, long accountId, long parentId, long before, int batch);
}
