package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.RoleHolder;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The work that a review pins. {@code integration} is the connection that the work came through; team work arrives through
 * no connection, so it has none (ADR 0165).
 */
public record ItemSnapshot(
        ItemRef item,
        ItemVersion version,
        @Nullable IntegrationRef integration,
        Map<String, String> state,
        List<RoleHolder> roles,
        ItemLabel label) {
    public ItemSnapshot {
        state = Map.copyOf(state);
        roles = List.copyOf(roles);
    }
}
