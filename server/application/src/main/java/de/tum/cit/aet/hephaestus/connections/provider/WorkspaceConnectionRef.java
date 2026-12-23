package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Names one connection of a workspace, also after it ended. It never stands for the connection that is active now:
 * {@code ConnectionQueries#findActive} answers that question. An attempt to connect has a {@link ConnectionTarget}.
 */
@NamedInterface(name = "provider", propagate = false)
public record WorkspaceConnectionRef(
        @NonNull IntegrationKind kind,
        long workspaceId,
        @Nullable String providerAccountId,
        long connectionId) {
    public WorkspaceConnectionRef {
        if (kind == null) throw new IllegalArgumentException("kind must not be null");
    }

    public IntegrationFamily family() {
        return kind.family();
    }
}
