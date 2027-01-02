package de.tum.cit.aet.hephaestus.context.entities.items.contract;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Stored events for review history and personal exports. The caller checks the audience of each read. */
public interface WorkEvents {
    /** Unknown events and events of another workspace have no entry. */
    List<Recorded> events(long workspaceId, List<UUID> ids);

    History history(long workspaceId, long itemId, int page, int size);

    record History(List<Recorded> events, long total) {}

    /** @param occurredAt when the act happened, or when Work recorded it if the provider gave no time of the act */
    record Recorded(
            UUID id,
            long itemId,
            String name,
            @Nullable String itemVersion,
            Instant occurredAt,
            String foundBy,
            @Nullable Instant pinDueAt,
            boolean merge,
            boolean timeUnknown) {}

    /**
     * One page of the events of all workspaces that Work recorded by {@code recordedBy}, in the order in which it
     * recorded them, after the event with this time and ID.
     */
    List<Key> page(Instant after, UUID id, Instant recordedBy, int size);

    /** @param stopped whether Work recorded why this event can start no review */
    record Key(UUID id, long workspaceId, long itemId, Instant recordedAt, boolean pinned, boolean stopped) {}

    /** Event keys for a person's export. A requester sees the state, an actor also sees the decision. */
    List<Attribution> attributedEvents(long workspaceId, long accountId, Long[] actorIds);

    record Attribution(UUID id, long workspaceId, boolean actor) {}
}
