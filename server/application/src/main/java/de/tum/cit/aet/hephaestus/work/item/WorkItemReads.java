package de.tum.cit.aet.hephaestus.work.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.contract.ScanFiles;
import de.tum.cit.aet.hephaestus.work.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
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

interface WorkItemReads extends Repository<Item, Long>, WorkItems, WorkEvents, ScanFiles {
    @Override
    @Query(value = """
        SELECT i.id FROM item i JOIN issue w ON w.id=i.source_id AND w.deleted_at IS NULL
        JOIN "user" a ON a.id=w.author_id AND a.provider_id=w.provider_id
        WHERE i.workspace_id=:workspaceId AND i.removed_at IS NULL AND i.kind IN ('scm.issue','scm.pull_request')
          AND CAST(a.native_id AS text)=ANY(CAST(:subjects AS text[]))
        UNION ALL
        SELECT i.id FROM item i JOIN outline_document d ON d.id=i.source_id AND d.workspace_id=i.workspace_id
        WHERE i.workspace_id=:workspaceId AND i.removed_at IS NULL AND i.kind='docs.document'
          AND d.created_by_subject=ANY(CAST(:subjects AS text[]))
        """, nativeQuery = true)
    List<Long> possibleAuthoredItems(long workspaceId, String[] subjects);

    @Override
    default Map<Long, Long> repositorySources(long workspaceId, Set<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        return repositoryParents(workspaceId, itemIds.toArray(Long[]::new)).stream()
                .collect(Collectors.toMap(RepositoryParent::getItemId, RepositoryParent::getSourceId));
    }

    @Query(value = """
        WITH RECURSIVE ancestry AS (
          SELECT id AS root,id,kind,parent_id,source_id FROM item
          WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS bigint[])) AND removed_at IS NULL
          UNION SELECT child.root,p.id,p.kind,p.parent_id,p.source_id
          FROM item p JOIN ancestry child ON p.id=child.parent_id
          WHERE p.workspace_id=:workspaceId AND p.removed_at IS NULL)
        SELECT root AS itemId,source_id AS sourceId FROM ancestry
        WHERE kind='scm.repository' AND source_id IS NOT NULL
        """, nativeQuery = true)
    List<RepositoryParent> repositoryParents(long workspaceId, Long[] ids);

    interface RepositoryParent {
        long getItemId();

        long getSourceId();
    }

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
    @Query(value = """
        SELECT w.state AS state, a.login AS authorLogin, a.name AS authorName, a.avatar_url AS authorAvatarUrl
        FROM item i JOIN issue w ON w.id = i.source_id AND w.deleted_at IS NULL
        JOIN item repo ON repo.id = i.parent_id AND repo.workspace_id = i.workspace_id
          AND repo.kind = 'scm.repository' AND repo.source_id = w.repository_id
        LEFT JOIN "user" a ON a.id = w.author_id AND a.provider_id = w.provider_id
        WHERE i.workspace_id = :workspaceId AND i.id = :itemId AND i.removed_at IS NULL
          AND (i.kind = 'scm.pull_request' AND w.issue_type = 'PULL_REQUEST'
            OR i.kind = 'scm.issue' AND w.issue_type = 'ISSUE')
        """, nativeQuery = true)
    @Nullable
    Presentation presentation(long workspaceId, long itemId);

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

        Instant getOccurredAt();

        boolean getPinned();

        boolean getStopped();
    }

    @WorkspaceAgnostic("The recovery of missed publications reads only keys. Each event is handled in its workspace.")
    @Query(value = """
        SELECT id,workspace_id AS "workspaceId",item_id AS "itemId",occurred_at AS "occurredAt",
               item_version IS NOT NULL AS pinned,stop_reason IS NOT NULL AS stopped
          FROM item_event WHERE (occurred_at,id)>(:occurredAt,:id) AND recorded_at<=:recordedBy
          ORDER BY occurred_at,id LIMIT :size
        """, nativeQuery = true)
    List<KeyRow> keyPage(Instant occurredAt, UUID id, Instant recordedBy, int size);

    @Override
    default List<Key> page(Instant occurredAt, UUID id, Instant recordedBy, int size) {
        return keyPage(occurredAt, id, recordedBy, size).stream()
                .map(row -> new Key(
                        row.getId(),
                        row.getWorkspaceId(),
                        row.getItemId(),
                        row.getOccurredAt(),
                        row.getPinned(),
                        row.getStopped()))
                .toList();
    }

    String RECORDED = "SELECT id,item_id AS itemId,name,item_version AS itemVersion,occurred_at AS occurredAt,"
            + "found_by AS foundBy,pin_due_at AS pinDueAt,name='scm.pull_request.merged' AS merge FROM item_event WHERE workspace_id=:workspaceId";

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
                row.getMerge());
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
            value = RECORDED + " AND item_id=:itemId ORDER BY occurred_at DESC,id DESC",
            countQuery = "SELECT count(*) FROM item_event WHERE workspace_id=:workspaceId AND item_id=:itemId",
            nativeQuery = true)
    Page<RecordedRow> historyRows(long workspaceId, long itemId, Pageable page);

    @Override
    default History history(long workspaceId, long itemId, int page, int size) {
        var found = historyRows(workspaceId, itemId, PageRequest.of(page, size));
        return new History(found.map(WorkItemReads::recorded).getContent(), found.getTotalElements());
    }

    @Query(
            value = "SELECT name,occurred_at AS occurredAt,item_version AS itemVersion,"
                    + "evidence_expires_at AS evidenceExpiresAt FROM item_event"
                    + " WHERE workspace_id=:workspaceId AND item_id=:itemId AND id=:eventId",
            nativeQuery = true)
    EventFact eventRow(long workspaceId, long itemId, UUID eventId);

    @Override
    default Event event(long workspaceId, long itemId, UUID eventId) {
        var row = eventRow(workspaceId, itemId, eventId);
        return new Event(row.getName(), row.getOccurredAt(), row.getItemVersion(), row.getEvidenceExpiresAt());
    }

    @Override
    default List<Long> scopeItems(
            long workspaceId, String kind, @Nullable Instant from, @Nullable Instant to, int limit) {
        var page = PageRequest.of(0, limit);
        return from == null
                ? scopeItems(workspaceId, kind, page)
                : scopeItemsInWindow(workspaceId, kind, from, Objects.requireNonNull(to), page);
    }

    interface EventFact {
        String getName();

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
                    + " AND kind <> 'design.board' ORDER BY id DESC",
            countQuery = "SELECT count(*) FROM item WHERE workspace_id=:ws AND (CAST(:kind AS text) IS NULL OR"
                    + " kind=:kind) AND kind <> 'design.board'",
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
