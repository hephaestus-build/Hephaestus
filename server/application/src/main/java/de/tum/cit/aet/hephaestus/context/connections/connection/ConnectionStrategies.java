package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * The one strategy of each tool that this process has. A tool that the instance turned off, and each tool in a process
 * without the server role, has none; each caller decides what that means for it.
 */
@Component
public class ConnectionStrategies {
    private final Map<IntegrationKind, ConnectionStrategy> strategies;

    public ConnectionStrategies(List<ConnectionStrategy> strategies) {
        this.strategies = strategies.stream()
                .collect(Collectors.toUnmodifiableMap(ConnectionStrategy::kind, Function.identity(), (a, b) -> {
                    throw new IllegalStateException(
                            "Two connection strategies for " + a.kind() + ": " + a.getClass() + " and " + b.getClass());
                }));
    }

    public Optional<ConnectionStrategy> find(IntegrationKind kind) {
        return Optional.ofNullable(strategies.get(kind));
    }

    public ConnectionStrategy require(IntegrationKind kind) {
        return find(kind)
                .orElseThrow(() -> new IllegalStateException("This process has no connection strategy for " + kind));
    }

    public Set<IntegrationKind> kinds() {
        return strategies.keySet();
    }
}
