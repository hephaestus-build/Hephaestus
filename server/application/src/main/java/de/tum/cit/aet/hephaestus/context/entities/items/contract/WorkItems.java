package de.tum.cit.aet.hephaestus.context.entities.items.contract;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    /** Hold the active item until the caller records the decision for its acting connection. */
    Optional<Long> holdActingConnection(long workspaceId, long itemId);

    /** Includes removed items. An unknown id or an id from another workspace has no row. */
    List<Stored> items(long workspaceId, Set<Long> itemIds);

    /** Every item of these kinds in the workspace, also a removed one. */
    List<Long> idsOfKinds(long workspaceId, Set<String> kinds);

    record Stored(
            long id,
            String kind,
            @Nullable Instant removedAt,
            @Nullable Long connectionId,
            @Nullable Long parentId,
            @Nullable Long submissionId) {}

    /** Only when all selected copies have the same owning repository. */
    @Nullable
    Long repositoryItemId(long workspaceId, long itemId);

    /** Active items in id order, optionally restricted to events in the half-open interval. */
    List<Long> scopeItems(long workspaceId, String kind, Instant from, Instant to, int limit);

    Event event(long workspaceId, long itemId, UUID eventId);

    record Event(String name, Instant occurredAt, @Nullable String itemVersion) {}

    /** Newest ids first. A private submission has no entry in the directory. */
    Directory directory(long workspaceId, @Nullable Set<String> kinds, int page, int size);

    record Directory(List<Long> ids, long total) {}
}
