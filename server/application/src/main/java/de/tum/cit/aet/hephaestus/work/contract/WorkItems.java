package de.tum.cit.aet.hephaestus.work.contract;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Stored item facts for a caller that checks the audience of its rows. These reads do not grant access. */
public interface WorkItems {
    /**
     * The kind of each requested item in this workspace, including removed items for historical records.
     * Unknown ids and ids of other workspaces have no entry.
     */
    Map<Long, String> kinds(long workspaceId, Set<Long> itemIds);

    /** Includes removed items. An unknown id or an id from another workspace has no row. */
    List<Stored> items(long workspaceId, Set<Long> itemIds);

    record Stored(
            long id,
            String kind,
            @Nullable Long sourceId,
            @Nullable Long parentId,
            @Nullable String path,
            @Nullable Instant removedAt) {}

    @Nullable
    Long repositoryItemId(long workspaceId, long itemId);

    List<Long> activeRepositoryIds(long workspaceId, long sourceId);

    /** Active items in id order, optionally restricted to events in the half-open interval. */
    List<Long> scopeItems(long workspaceId, String kind, @Nullable Instant from, @Nullable Instant to, int limit);

    Event event(long workspaceId, long itemId, UUID eventId);

    record Event(
            String name,
            String state,
            Instant occurredAt,
            @Nullable String itemVersion,
            @Nullable Instant evidenceExpiresAt) {}

    /** Unknown events and events of another workspace have no entry. Only a webhook or a sync supplies the time of
     * a change at the tool. An event found another way still says whether it was a merge. */
    Map<UUID, EventTime> eventTimes(long workspaceId, Set<UUID> eventIds);

    record EventTime(long itemId, @Nullable Instant occurredAt, boolean merge) {}

    /** Newest ids first. A private submission has no entry in the directory. */
    Directory directory(long workspaceId, @Nullable String kind, int page, int size);

    record Directory(List<Long> ids, long total) {}
}
