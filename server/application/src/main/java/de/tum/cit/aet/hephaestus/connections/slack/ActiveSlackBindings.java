package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionGuard;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ActiveSlackBindings implements SlackBindings {

    private final ActiveConnectionGuard activeConnections;

    @Override
    public Optional<Long> resolveWorkspaceId(String teamId) {
        return activeConnections.findOwner(IntegrationKind.SLACK, teamId);
    }

    @Override
    public <T> Optional<T> whileConnected(long workspaceId, String teamId, Supplier<T> work) {
        return activeConnections.whileActive(workspaceId, IntegrationKind.SLACK, teamId, work);
    }
}
