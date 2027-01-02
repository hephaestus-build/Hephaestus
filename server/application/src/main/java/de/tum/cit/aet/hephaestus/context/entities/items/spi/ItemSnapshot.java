package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The work that a review pins. {@code integration} is the connection that the work came through; a board arrives through
 * no connection, so it has none (ADR 0165).
 */
public record ItemSnapshot(
        ItemRef item,
        ItemVersion version,
        @Nullable WorkspaceConnectionRef integration,
        Map<String, String> state,
        List<RoleHolder> roles,
        ItemLabel label) {
    public ItemSnapshot {
        state = Map.copyOf(state);
        roles = List.copyOf(roles);
    }
}
