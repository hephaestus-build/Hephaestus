package de.tum.cit.aet.hephaestus.work.item;

import de.tum.cit.aet.hephaestus.work.contract.ScanFiles;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

interface WorkItemReads extends Repository<Item, Long>, WorkItems, ScanFiles {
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

    interface KindRow {
        long getId();

        String getKind();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
        SELECT id FROM item WHERE workspace_id=:workspaceId AND parent_id=:parentId AND kind='scm.file'
        AND removed_at IS NULL AND created_at<:before ORDER BY id FOR UPDATE
        """, nativeQuery = true)
    List<Long> lockPreviousFiles(long workspaceId, long parentId, Instant before);

    @Query(
            value = "SELECT COUNT(*) FROM item WHERE workspace_id=:workspaceId AND parent_id=:parentId"
                    + " AND kind='scm.file' AND id=ANY(CAST(:ids AS bigint[]))",
            nativeQuery = true)
    long countFiles(long workspaceId, long parentId, Long[] ids);

    @Override
    default long countSelectedFiles(long workspaceId, long parentId, Set<Long> itemIds) {
        return itemIds.isEmpty() ? 0 : countFiles(workspaceId, parentId, itemIds.toArray(Long[]::new));
    }

    @Override
    @Query(value = """
        WITH RECURSIVE ancestry AS (SELECT id,kind,parent_id FROM item WHERE workspace_id=:workspaceId AND
        id=:itemId UNION SELECT parent.id,parent.kind,parent.parent_id FROM item parent JOIN
        ancestry child ON child.parent_id=parent.id WHERE parent.workspace_id=:workspaceId)
        SELECT id FROM ancestry WHERE kind='scm.repository'
        """, nativeQuery = true)
    @Nullable
    Long repositoryItemId(long workspaceId, long itemId);

    @Override
    @Query(
            value = "SELECT id FROM item WHERE workspace_id=:workspaceId AND kind='scm.repository'"
                    + " AND source_id=:sourceId AND removed_at IS NULL",
            nativeQuery = true)
    List<Long> activeRepositoryIds(long workspaceId, long sourceId);

    @Query(
            value = "SELECT i.id FROM item i WHERE i.workspace_id=:workspaceId AND i.kind=:kind"
                    + " AND i.removed_at IS NULL ORDER BY i.id",
            nativeQuery = true)
    List<Long> scopeItems(long workspaceId, String kind, Pageable page);

    @Query(value = """
        SELECT i.id FROM item i WHERE i.workspace_id=:workspaceId AND i.kind=:kind AND i.removed_at IS NULL
        AND EXISTS(SELECT 1 FROM item_event e WHERE e.workspace_id=i.workspace_id AND e.item_id=i.id
        AND e.occurred_at>=:from AND e.occurred_at<:to) ORDER BY i.id
        """, nativeQuery = true)
    List<Long> scopeItemsInWindow(long workspaceId, String kind, Instant from, Instant to, Pageable page);

    @Query(
            value = "SELECT name,occurred_at AS occurredAt,item_version AS itemVersion,state,"
                    + "evidence_expires_at AS evidenceExpiresAt FROM item_event"
                    + " WHERE workspace_id=:workspaceId AND item_id=:itemId AND id=:eventId",
            nativeQuery = true)
    EventFact eventRow(long workspaceId, long itemId, UUID eventId);

    @Override
    default Event event(long workspaceId, long itemId, UUID eventId) {
        var row = eventRow(workspaceId, itemId, eventId);
        return new Event(
                row.getName(), row.getState(), row.getOccurredAt(), row.getItemVersion(), row.getEvidenceExpiresAt());
    }

    @Override
    default List<Long> scopeItems(
            long workspaceId, String kind, @Nullable Instant from, @Nullable Instant to, int limit) {
        var page = PageRequest.of(0, limit);
        return from == null
                ? scopeItems(workspaceId, kind, page)
                : scopeItemsInWindow(workspaceId, kind, from, Objects.requireNonNull(to), page);
    }

    @Query(value = """
        SELECT id, item_id AS itemId,
               CASE WHEN found_by IN ('WEBHOOK','SYNC') THEN occurred_at END AS occurredAt,
               name='scm.pull_request.merged' AS merged
          FROM item_event WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS uuid[]))
        """, nativeQuery = true)
    List<EventTimeRow> readEventTimes(long workspaceId, UUID[] ids);

    interface EventTimeRow {
        UUID getId();

        long getItemId();

        @Nullable
        Instant getOccurredAt();

        boolean getMerged();
    }

    @Override
    default Map<UUID, EventTime> eventTimes(long workspaceId, Set<UUID> eventIds) {
        if (eventIds.isEmpty()) return Map.of();
        return readEventTimes(workspaceId, eventIds.toArray(UUID[]::new)).stream()
                .collect(Collectors.toUnmodifiableMap(
                        EventTimeRow::getId,
                        row -> new EventTime(row.getItemId(), row.getOccurredAt(), row.getMerged())));
    }

    interface EventFact {
        String getName();

        String getState();

        Instant getOccurredAt();

        @Nullable
        String getItemVersion();

        /** When the occasion's retained record may no longer be used, also once it is removed; null when it kept none. */
        @Nullable
        Instant getEvidenceExpiresAt();
    }

    @Query(
            value = "SELECT id,kind,source_id AS sourceId,parent_id AS parentId,path,removed_at AS removedAt"
                    + " FROM item WHERE workspace_id=:ws AND id = ANY(CAST(:ids AS bigint[]))",
            nativeQuery = true)
    List<ItemRow> readItems(long ws, Long[] ids);

    @Override
    default List<Stored> items(long workspaceId, Set<Long> itemIds) {
        if (itemIds.isEmpty()) return List.of();
        return readItems(workspaceId, itemIds.toArray(Long[]::new)).stream()
                .map(row -> new Stored(
                        row.getId(),
                        row.getKind(),
                        row.getSourceId(),
                        row.getParentId(),
                        row.getPath(),
                        row.getRemovedAt()))
                .toList();
    }

    @Query(
            value = "SELECT id FROM item WHERE workspace_id=:ws AND (CAST(:kind AS text) IS NULL OR kind=:kind)"
                    + " AND kind NOT LIKE 'team.%' AND kind <> 'design.board' ORDER BY id DESC",
            countQuery = "SELECT count(*) FROM item WHERE workspace_id=:ws AND (CAST(:kind AS text) IS NULL OR"
                    + " kind=:kind) AND kind NOT LIKE 'team.%' AND kind <> 'design.board'",
            nativeQuery = true)
    Page<Long> directory(long ws, @Nullable String kind, Pageable page);

    interface ItemRow {
        long getId();

        String getKind();

        @Nullable
        Long getSourceId();

        @Nullable
        Long getParentId();

        @Nullable
        String getPath();

        @Nullable
        Instant getRemovedAt();
    }

    @Override
    default Directory directory(long workspaceId, @Nullable String kind, int page, int size) {
        var found = directory(workspaceId, kind, PageRequest.of(page, size));
        return new Directory(found.getContent(), found.getTotalElements());
    }
}
