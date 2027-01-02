package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaLimits;
import de.tum.cit.aet.hephaestus.context.sync.CronSchedules;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FigmaConnectionSyncStateProvider implements ConnectionSyncStateProvider {
    private final FigmaSync sync;
    private final ConnectionStatus hooks;
    private final FigmaLimits limits;
    private final Clock clock;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public @Nullable Duration syncInterval() {
        return CronSchedules.interval(sync.schedule(), clock);
    }

    @Override
    public ConnectionSyncDetails describe(WorkspaceConnectionRef ref, long connectionId) {
        return new ConnectionSyncDetails(
                hooks.hasWebhook(ref.workspaceId(), connectionId),
                CronSchedules.nextRun(sync.schedule(), clock),
                syncInterval(),
                Optional.ofNullable(ref.providerAccountId())
                        .flatMap(limits::limitOf)
                        .orElse(null),
                null,
                false);
    }

    @Override
    public List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId) {
        return sync.list(ref.workspaceId(), connectionId).stream()
                .map(included -> new SyncResourceState(SyncResourceState.State.ACTIVE, included.syncedAt(), null))
                .toList();
    }
}
