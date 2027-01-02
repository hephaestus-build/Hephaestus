package de.tum.cit.aet.hephaestus.evaluation.cases;

import java.util.List;
import java.util.UUID;

/** The caller binds the owner before it resolves the addresses for cleanup. */
public interface CalibrationSessions {
    List<UUID> findConversationIds(long workspaceId, long accountId, boolean includeUnbound);

    List<UUID> findConversationIdsOfCase(long workspaceId, long accountId, UUID captureId);

    boolean existsSession(long workspaceId, long accountId, UUID id);
}
