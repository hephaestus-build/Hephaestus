package de.tum.cit.aet.hephaestus.work.contract;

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

    record Recorded(
            UUID id,
            long itemId,
            String name,
            @Nullable String itemVersion,
            Instant occurredAt,
            String foundBy,
            @Nullable Instant pinDueAt,
            boolean merge) {}

    /** Event keys for a person's export. A requester sees the state, an actor also sees the decision. */
    List<Attribution> attributedEvents(long accountId, Long[] actorIds);

    record Attribution(UUID id, long workspaceId, boolean actor) {}
}
