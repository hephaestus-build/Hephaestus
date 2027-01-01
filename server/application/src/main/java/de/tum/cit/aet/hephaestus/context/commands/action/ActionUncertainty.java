package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Resolves uncertain writes and reports the lanes they still hold. */
@Component
@RequiredArgsConstructor
class ActionUncertainty {
    private final AgentActionRepository actions;

    Optional<UUID> unresolvedWithKeyPrefix(long workspaceId, String prefix) {
        return actions.unresolvedWithKeyPrefix(workspaceId, prefix);
    }

    Optional<String> deliveryKey(long workspaceId, UUID id) {
        return actions.deliveryKey(workspaceId, id);
    }

    Optional<String> payload(long workspaceId, UUID id) {
        return actions.payload(workspaceId, id);
    }

    boolean resolveUncertainty(long workspaceId, UUID id, UncertaintyResolution resolution) {
        return actions.resolveUncertainty(workspaceId, id, resolution.name()) == 1;
    }

    int resolveErased(long workspaceId, Collection<String> prefixes) {
        return prefixes.isEmpty() ? 0 : actions.resolveErased(workspaceId, prefixes.toArray(String[]::new));
    }

    record BlockedWorkLanes(long lanes, long oldestSeconds) {}

    BlockedWorkLanes blockedWorkLanes() {
        return actions.blockedWorkLanes()
                .map(row -> new BlockedWorkLanes(row.getLanes(), row.getOldestBlockedSeconds()))
                .orElse(new BlockedWorkLanes(0, 0));
    }
}
