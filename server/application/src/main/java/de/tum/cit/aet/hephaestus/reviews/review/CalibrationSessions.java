package de.tum.cit.aet.hephaestus.reviews.review;

import java.util.List;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The caller binds the owner before it resolves the addresses for cleanup. */
@NamedInterface(name = "review", propagate = false)
public interface CalibrationSessions {
    List<UUID> findConversationIds(long workspaceId, long accountId, boolean includeUnbound);

    List<UUID> findConversationIdsOfCase(long workspaceId, long accountId, UUID captureId);

    boolean existsSession(long workspaceId, long accountId, UUID id);
}
