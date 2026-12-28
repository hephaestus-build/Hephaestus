package de.tum.cit.aet.hephaestus.work.contract;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Stored item facts for a caller that checks the audience of its rows. These reads do not grant access. */
public interface WorkItems {
    /** Candidate items only. Provider subjects can collide. Check the source and account before showing a result. */
    List<Long> possibleAuthoredItems(long workspaceId, String[] subjects);

    /**
     * The kind of each requested item in this workspace, including removed items for historical records.
     * Unknown ids and ids of other workspaces have no entry.
     */
    Map<Long, String> kinds(long workspaceId, Set<Long> itemIds);

    /** Includes removed items. An unknown id or an id from another workspace has no row. */
    List<Stored> items(long workspaceId, Set<Long> itemIds);

    /** The state and known author of work in the provider mirror. The caller checks access first. */
    @Nullable
    Presentation presentation(long workspaceId, long itemId);

    record Presentation(
            String state,
            @Nullable String authorLogin,
            @Nullable String authorName,
            @Nullable String authorAvatarUrl) {}

    record Stored(
            long id,
            String kind,
            @Nullable Long sourceId,
            @Nullable Long parentId,
            @Nullable String path,
            @Nullable Instant removedAt) {}

    @Nullable
    Long repositoryItemId(long workspaceId, long itemId);

    /** Maps work items to the source repository that owns each of them. */
    Map<Long, Long> repositorySources(long workspaceId, Set<Long> itemIds);

    List<Long> activeRepositoryIds(long workspaceId, long sourceId);

    /** Active items in id order, optionally restricted to events in the half-open interval. */
    List<Long> scopeItems(long workspaceId, String kind, @Nullable Instant from, @Nullable Instant to, int limit);

    Event event(long workspaceId, long itemId, UUID eventId);

    record Event(
            String name,
            Instant occurredAt,
            @Nullable String itemVersion,
            @Nullable Instant evidenceExpiresAt) {}

    /** Newest ids first. A private submission has no entry in the directory. */
    Directory directory(long workspaceId, @Nullable String kind, int page, int size);

    record Directory(List<Long> ids, long total) {}
}
