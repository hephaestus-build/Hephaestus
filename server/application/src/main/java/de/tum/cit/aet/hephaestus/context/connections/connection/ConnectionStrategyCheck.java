package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Stops the server's start when a tool that is turned on cannot connect, or when a tool can connect but is not one of
 * the connectable tools.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectionStrategyCheck {
    private final List<ConnectableTool> tools;
    private final ConnectionStrategies strategies;

    @PostConstruct
    void validate() {
        List<String> gaps = new ArrayList<>();
        strategies.kinds().stream()
                .filter(kind -> tools.stream().noneMatch(tool -> tool.kind().equals(kind)))
                .forEach(kind -> gaps.add(kind + " has a ConnectionStrategy bean, but no ConnectableTool bean"));
        tools.stream()
                .filter(tool -> tool.turnedOn() && strategies.find(tool.kind()).isEmpty())
                .forEach(tool -> gaps.add(tool.kind() + " has no ConnectionStrategy bean"));
        for (var tool : tools) {
            strategies.find(tool.kind()).ifPresent(strategy -> tool.kind().requireSameDeclaration(strategy.kind()));
        }
        if (!gaps.isEmpty()) {
            throw new IllegalStateException("A tool is not complete:\n  - " + String.join("\n  - ", gaps));
        }
    }
}
