package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@ConditionalOnServerRole
@Component
final class ConnectionStrategies {

    private final Map<IntegrationKind, ConnectionStrategy> strategies;
    private final Set<IntegrationKind> connectable;

    ConnectionStrategies(List<ConnectionStrategy> strategyBeans, List<WorkspaceProviderAvailability> providers) {
        this.strategies = strategyBeans.stream()
                .collect(Collectors.toUnmodifiableMap(ConnectionStrategy::kind, s -> s, (a, b) -> {
                    throw new IllegalStateException("Duplicate ConnectionStrategy for kind=" + a.kind()
                            + ": "
                            + a.getClass()
                            + " vs "
                            + b.getClass());
                }));
        // A disabled source still needs its lifecycle strategy to erase a previous installation.
        var enabledSources = providers.stream()
                .filter(provider -> provider.hintUrl().isPresent())
                .map(WorkspaceProviderAvailability::kind)
                .collect(Collectors.toSet());
        this.connectable = strategies.keySet().stream()
                .filter(kind -> kind.family() != IntegrationFamily.SCM || enabledSources.contains(kind))
                .collect(Collectors.toUnmodifiableSet());
    }

    @Nullable
    ConnectionStrategy forKind(IntegrationKind kind) {
        return strategies.get(kind);
    }

    Set<IntegrationKind> connectable() {
        return connectable;
    }
}
