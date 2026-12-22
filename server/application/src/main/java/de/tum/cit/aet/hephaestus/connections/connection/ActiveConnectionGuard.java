package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs a write that a disconnect must erase, under the lifecycle lock of the connection it came through. A disconnect
 * takes the same lock before it erases the connection's content, so either the disconnect committed first and the
 * write does not run, or the disconnect waits and then erases what the write stored.
 */
@Component
@RequiredArgsConstructor
public class ActiveConnectionGuard {

    private final ConnectionRepository connections;

    /**
     * Runs {@code work} in one transaction while the workspace's ACTIVE connection of this kind is the only ACTIVE one
     * for {@code providerAccountId}.
     *
     * @return what {@code work} returned; empty when the connection ended
     */
    @Transactional
    public <T> Optional<T> whileActive(
            long workspaceId, IntegrationKind kind, String providerAccountId, Supplier<T> work) {
        Optional<Connection> active = connections.findActive(workspaceId, kind);
        if (active.isEmpty()) return Optional.empty();
        connections.acquireLifecycleLock(Objects.requireNonNull(active.get().getId()), workspaceId);
        if (!findOwner(kind, providerAccountId).equals(Optional.of(workspaceId))) return Optional.empty();
        return Optional.ofNullable(work.get());
    }

    /** The workspace of the only ACTIVE connection for {@code providerAccountId}. Two of them name no workspace. */
    public Optional<Long> findOwner(IntegrationKind kind, String providerAccountId) {
        if (providerAccountId.isBlank()) return Optional.empty();
        List<Long> owners = connections.findWorkspaceIdsByKindAndProviderAccountIdAndState(
                kind, providerAccountId, IntegrationState.ACTIVE, Limit.of(2));
        return owners.size() == 1 ? Optional.of(owners.getFirst()) : Optional.empty();
    }
}
