package de.tum.cit.aet.hephaestus.context.entities.items.item;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface WorkItemReads extends Repository<Item, Long>, WorkItems, WorkEvents {
    @Override
    default Map<Long, String> kinds(long workspaceId, Set<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        return readKinds(workspaceId, itemIds.toArray(Long[]::new)).stream()
                .collect(Collectors.toUnmodifiableMap(KindRow::getId, KindRow::getKind));
    }

    @Query(
            value = "SELECT id, kind FROM item WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS bigint[]))",
            nativeQuery = true)
    List<KindRow> readKinds(long workspaceId, Long[] ids);

    @Override
    @Query(value = "SELECT id FROM item WHERE workspace_id = :workspaceId AND kind IN (:kinds)", nativeQuery = true)
    List<Long> idsOfKinds(long workspaceId, Set<String> kinds);

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
            SELECT acting_connection_id FROM item
            WHERE workspace_id=:workspaceId AND id=:itemId AND removed_at IS NULL
              AND acting_connection_id IS NOT NULL FOR SHARE
            """, nativeQuery = true)
    Optional<Long> holdActingConnection(long workspaceId, long itemId);

    interface KindRow {
        long getId();

        String getKind();
    }

    @Override
    @Query(value = """
        WITH RECURSIVE ancestry(connection_id,item_id,parent_item_id) AS (
            SELECT c.connection_id,c.item_id,c.parent_item_id FROM item_connection c
            JOIN connection source ON (source.workspace_id,source.id)=(c.workspace_id,c.connection_id)
            WHERE c.workspace_id=:workspaceId AND c.item_id=:itemId
                AND source.state='ACTIVE'
            UNION
            SELECT p.connection_id,p.item_id,p.parent_item_id FROM item_connection p
            JOIN ancestry a ON (p.connection_id,p.item_id)=(a.connection_id,a.parent_item_id)
            WHERE p.workspace_id=:workspaceId
        )
        SELECT min(i.id) FROM ancestry a JOIN item i ON i.workspace_id=:workspaceId AND i.id=a.item_id
        WHERE i.kind IN ('github.repository','gitlab.project') AND i.removed_at IS NULL
        HAVING count(DISTINCT i.id)=1
        """, nativeQuery = true)
    @Nullable
    Long repositoryItemId(long workspaceId, long itemId);

    @Query(value = """
        SELECT i.id FROM item i WHERE i.workspace_id=:workspaceId AND i.kind=:kind AND i.removed_at IS NULL
        AND EXISTS(SELECT 1 FROM item_event e WHERE e.workspace_id=i.workspace_id AND e.item_id=i.id
        AND coalesce(e.occurred_at,e.recorded_at)>=:from AND coalesce(e.occurred_at,e.recorded_at)<:to) ORDER BY i.id
        """, nativeQuery = true)
    List<Long> scopeItemsInWindow(long workspaceId, String kind, Instant from, Instant to, Pageable page);

    interface AttributionRow {
        UUID getId();

        long getWorkspaceId();

        boolean getActor();
    }

    @Override
    default List<Attribution> attributedEvents(long accountId, Long[] actorIds) {
        return attributedKeys(accountId, actorIds).stream()
                .map(row -> new Attribution(row.getId(), row.getWorkspaceId(), row.getActor()))
                .toList();
    }

    @WorkspaceAgnostic(
            "A personal export selects the event keys for the frozen account and provider users across workspaces.")
    @Query(value = """
        SELECT id,workspace_id AS "workspaceId",COALESCE(actor_user_id=ANY(CAST(:actorIds AS bigint[])),false) AS actor
          FROM item_event WHERE requested_by_id=:accountId OR actor_user_id=ANY(CAST(:actorIds AS bigint[]))
          ORDER BY workspace_id,id
        """, nativeQuery = true)
    List<AttributionRow> attributedKeys(long accountId, Long[] actorIds);

    interface KeyRow {
        UUID getId();

        long getWorkspaceId();

        long getItemId();

        Instant getRecordedAt();

        boolean getPinned();

        boolean getStopped();
    }

    @WorkspaceAgnostic("The recovery of missed publications reads only keys. Each event is handled in its workspace.")
    @Query(value = """
        SELECT id,workspace_id AS "workspaceId",item_id AS "itemId",recorded_at AS "recordedAt",
               item_version IS NOT NULL AS pinned,stop_reason IS NOT NULL AS stopped
          FROM item_event WHERE (recorded_at,id)>(:after,:id) AND recorded_at<=:recordedBy
          ORDER BY recorded_at,id LIMIT :size
        """, nativeQuery = true)
    List<KeyRow> keyPage(Instant after, UUID id, Instant recordedBy, int size);

    @Override
    default List<Key> page(Instant after, UUID id, Instant recordedBy, int size) {
        return keyPage(after, id, recordedBy, size).stream()
                .map(row -> new Key(
                        row.getId(),
                        row.getWorkspaceId(),
                        row.getItemId(),
                        row.getRecordedAt(),
                        row.getPinned(),
                        row.getStopped()))
                .toList();
    }

    String RECORDED = "SELECT id,item_id AS itemId,name,item_version AS itemVersion,"
            + "coalesce(occurred_at,recorded_at) AS occurredAt,"
            + "stop_reason IS NOT DISTINCT FROM 'TIME_UNKNOWN' AS timeUnknown,"
            + "found_by AS foundBy,pin_due_at AS pinDueAt,name IN ('github.pull_request.merged',"
            + "'gitlab.merge_request.merged') AS merge FROM item_event WHERE workspace_id=:workspaceId";

    interface RecordedRow {
        UUID getId();

        long getItemId();

        String getName();

        @Nullable
        String getItemVersion();

        Instant getOccurredAt();

        FoundBy getFoundBy();

        @Nullable
        Instant getPinDueAt();

        boolean getMerge();

        boolean getTimeUnknown();
    }

    private static Recorded recorded(RecordedRow row) {
        return new Recorded(
                row.getId(),
                row.getItemId(),
                row.getName(),
                row.getItemVersion(),
                row.getOccurredAt(),
                row.getFoundBy().name(),
                row.getPinDueAt(),
                row.getMerge(),
                row.getTimeUnknown());
    }

    @Query(value = RECORDED + " AND id IN (:ids)", nativeQuery = true)
    List<RecordedRow> recordedEvents(long workspaceId, List<UUID> ids);

    @Override
    default List<Recorded> events(long workspaceId, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        return recordedEvents(workspaceId, ids).stream()
                .map(WorkItemReads::recorded)
                .toList();
    }

    @Query(
            value = RECORDED + " AND item_id=:itemId ORDER BY coalesce(occurred_at,recorded_at) DESC,id DESC",
            countQuery = "SELECT count(*) FROM item_event WHERE workspace_id=:workspaceId AND item_id=:itemId",
            nativeQuery = true)
    Page<RecordedRow> historyRows(long workspaceId, long itemId, Pageable page);

    @Override
    default History history(long workspaceId, long itemId, int page, int size) {
        var found = historyRows(workspaceId, itemId, PageRequest.of(page, size));
        return new History(found.map(WorkItemReads::recorded).getContent(), found.getTotalElements());
    }

    @Query(
            value = "SELECT name,recorded_at AS recordedAt,item_version AS itemVersion FROM item_event"
                    + " WHERE workspace_id=:workspaceId AND item_id=:itemId AND id=:eventId",
            nativeQuery = true)
    EventFact eventRow(long workspaceId, long itemId, UUID eventId);

    @Override
    default Event event(long workspaceId, long itemId, UUID eventId) {
        var row = eventRow(workspaceId, itemId, eventId);
        return new Event(row.getName(), row.getRecordedAt(), row.getItemVersion());
    }

    @Override
    default List<Long> scopeItems(long workspaceId, String kind, Instant from, Instant to, int limit) {
        var page = PageRequest.of(0, limit);
        return scopeItemsInWindow(workspaceId, kind, from, to, page);
    }

    interface EventFact {
        String getName();

        Instant getRecordedAt();

        @Nullable
        String getItemVersion();
    }

    @Query(value = """
            SELECT i.id,i.kind,i.removed_at AS removedAt,i.acting_connection_id AS connectionId,
                   c.parent_item_id AS parentId,i.submission_id AS submissionId FROM item i
            LEFT JOIN item_connection c ON (c.workspace_id,c.item_id,c.connection_id)
                =(i.workspace_id,i.id,i.acting_connection_id)
            WHERE i.workspace_id=:ws AND i.id = ANY(CAST(:ids AS bigint[]))
            """, nativeQuery = true)
    List<ItemRow> readItems(long ws, Long[] ids);

    @Override
    default List<Stored> items(long workspaceId, Set<Long> itemIds) {
        if (itemIds.isEmpty()) return List.of();
        return readItems(workspaceId, itemIds.toArray(Long[]::new)).stream()
                .map(row -> new Stored(
                        row.getId(),
                        row.getKind(),
                        row.getRemovedAt(),
                        row.getConnectionId(),
                        row.getParentId(),
                        row.getSubmissionId()))
                .toList();
    }

    String DIRECTORY = " FROM item WHERE workspace_id=:ws AND kind <> 'design.board'"
            + " AND (:allKinds OR kind=ANY(CAST(:kinds AS text[])))";

    @Query(
            value = "SELECT id" + DIRECTORY + " ORDER BY id DESC",
            countQuery = "SELECT count(*)" + DIRECTORY,
            nativeQuery = true)
    Page<Long> directory(long ws, boolean allKinds, String[] kinds, Pageable page);

    interface ItemRow {
        long getId();

        String getKind();

        @Nullable
        Instant getRemovedAt();

        @Nullable
        Long getConnectionId();

        @Nullable
        Long getParentId();

        @Nullable
        Long getSubmissionId();
    }

    @Override
    default Directory directory(long workspaceId, @Nullable Set<String> kinds, int page, int size) {
        var found = directory(
                workspaceId,
                kinds == null,
                kinds == null ? new String[0] : kinds.toArray(String[]::new),
                PageRequest.of(page, size));
        return new Directory(found.getContent(), found.getTotalElements());
    }
}
