package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceReviews;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The first step after connecting: turns on Reviews, and allows each action of the connection or none. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectionReviews {
    private final ConnectionPermissions permissions;
    private final WorkspaceReviews settings;

    private static boolean comments(Map<Operation, Boolean> actions) {
        return actions.getOrDefault(Operation.COMMENT, false) || actions.getOrDefault(Operation.REPLY, false);
    }

    /** Whether Hephaestus may write a comment or a reply, whatever else is allowed. */
    @Transactional(readOnly = true)
    public boolean enabled(long workspaceId, long id) {
        return comments(permissions.list(workspaceId, id));
    }

    @Transactional
    public void choose(long workspaceId, long id, long actor, boolean enabled) {
        var supported = permissions.list(workspaceId, id).keySet();
        if (enabled && supported.isEmpty())
            throw new AccessForbiddenException("This connection does not support comments.");
        permissions.choose(workspaceId, id, actor, enabled ? supported : Set.of());
        settings.enableReviews(workspaceId);
    }
}
