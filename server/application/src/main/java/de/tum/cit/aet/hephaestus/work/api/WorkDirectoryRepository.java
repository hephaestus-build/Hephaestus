package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

interface WorkDirectoryRepository extends Repository<Item, Long> {

    record Candidate(
            long workspaceId,
            long id,
            String kind,
            @Nullable Long sourceId,
            @Nullable Long parentId,
            @Nullable String path,
            @Nullable Long connectionId,
            @Nullable String sourceTool,
            @Nullable UUID version,
            @Nullable Instant capturedAt,
            @Nullable String title) {
        ItemRef ref() {
            return new ItemRef(workspaceId, id, new ItemKind(kind), sourceId, parentId, path, connectionId, sourceTool);
        }
    }

    // Only the sender's latest live version. A different sender's title, time and sequence stay private.
    String CANDIDATES = """
        SELECT i.workspace_id,i.id,i.kind,i.source_id,i.parent_id,i.path,own.connection_id,i.source_tool,
               sent.id AS version,sent.captured_at,sent.title
        FROM item i LEFT JOIN LATERAL (SELECT s.connection_id FROM item_source s WHERE s.item_id=i.id LIMIT 1) own ON true
        LEFT JOIN LATERAL (
            SELECT v.id,v.captured_at,v.title
            FROM captured_work w JOIN captured_version v ON v.workspace_id=w.workspace_id AND v.work_id=w.id
            WHERE i.source_tool IS NULL AND i.parent_id IS NULL AND w.workspace_id=i.workspace_id
                AND w.kind=i.kind AND w.id=i.source_id AND v.account_id=:accountId
                AND v.expires_at>clock_timestamp()
            ORDER BY v.sequence_number DESC LIMIT 1
        ) sent ON true
        WHERE i.workspace_id=:workspaceId AND i.removed_at IS NULL
          AND (i.source_tool IS NOT NULL OR sent.id IS NOT NULL)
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
        AND i.parent_id=:parentId AND i.id<:before
        ORDER BY i.id DESC LIMIT :batch
        """)
    List<Candidate> children(long workspaceId, long accountId, long parentId, long before, int batch);
}
