package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation.ReconnectSource;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** The tools that an administrator can connect on this instance now. */
@ConditionalOnServerRole
@Component
final class ConnectableKinds {
    private final ConnectionStrategies strategies;
    private final Set<IntegrationKind> kinds;
    private final Set<IntegrationKind> reconnectable;

    ConnectableKinds(ConnectionStrategies strategies, List<WorkspaceProviderAvailability> providers) {
        this.strategies = strategies;
        // A disabled source still needs its lifecycle strategy to erase a previous installation.
        var enabledSources = providers.stream()
                .filter(provider -> provider.hintUrl().isPresent())
                .map(WorkspaceProviderAvailability::kind)
                .collect(Collectors.toSet());
        this.kinds = strategies.kinds().stream()
                .filter(kind -> kind.family() != IntegrationFamily.SCM || enabledSources.contains(kind))
                .collect(Collectors.toUnmodifiableSet());
        this.reconnectable = kinds.stream()
                .filter(kind -> strategies.require(kind).reconnectsSource())
                .collect(Collectors.toUnmodifiableSet());
    }

    Set<IntegrationKind> all() {
        return kinds;
    }

    /** Whether an administrator can connect the source again that the workspace had before a disconnect. */
    boolean reconnects(IntegrationKind kind) {
        return reconnectable.contains(kind);
    }

    /** Joins the transaction that connected the source again. */
    void reconnected(IntegrationKind kind, long workspaceId, ReconnectSource source) {
        strategies.require(kind).reconnected(workspaceId, source);
    }
}
