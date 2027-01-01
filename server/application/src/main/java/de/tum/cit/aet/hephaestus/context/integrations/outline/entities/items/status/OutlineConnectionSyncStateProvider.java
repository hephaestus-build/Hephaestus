package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceCount;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.sync.CronSchedules;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Read-only Outline sync state built from persisted connection, collection, and document data. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineConnectionSyncStateProvider implements ConnectionSyncStateProvider {

    private final Outline sources;
    private final ConnectionStatus hooks;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineDocumentRepository documentRepository;
    private final String syncCron;
    private final Clock clock;

    public OutlineConnectionSyncStateProvider(
            Outline sources,
            ConnectionStatus hooks,
            OutlineCollectionRepository collectionRepository,
            OutlineDocumentRepository documentRepository,
            Clock clock,
            @Value("${hephaestus.integration.outline.sync.cron:0 0 */6 * * *}") String syncCron) {
        this.sources = sources;
        this.hooks = hooks;

        this.collectionRepository = collectionRepository;
        this.documentRepository = documentRepository;
        this.syncCron = syncCron;
        this.clock = clock;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public @Nullable Duration syncInterval() {
        return CronSchedules.interval(syncCron, clock);
    }

    @Override
    public ConnectionSyncDetails describe(WorkspaceConnectionRef ref, long connectionId) {
        var source = sources.recorded(ref.workspaceId(), connectionId);
        Boolean webhookRegistered = source.map(ignored -> hooks.hasWebhook(ref.workspaceId(), connectionId))
                .orElse(null);

        RateLimitSnapshot rateLimit = source.map(Outline.Server::limit).orElse(null);

        return new ConnectionSyncDetails(
                webhookRegistered, CronSchedules.nextRun(syncCron, clock), syncInterval(), rateLimit, null, false);
    }

    @Override
    public List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId) {
        long workspaceId = ref.workspaceId();
        Map<String, Long> itemCountByCollectionId =
                documentRepository.countLiveByCollection(workspaceId, connectionId).stream()
                        .collect(Collectors.toMap(row -> (String) row[0], row -> (Long) row[1]));

        return collectionRepository.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                .map(collection -> toResourceState(collection, itemCountByCollectionId))
                .toList();
    }

    private SyncResourceState toResourceState(OutlineCollection collection, Map<String, Long> itemCountByCollectionId) {
        long itemCount = itemCountByCollectionId.getOrDefault(collection.getCollectionId(), 0L);
        String name = collection.getName() != null && !collection.getName().isBlank()
                ? collection.getName()
                : collection.getCollectionId();
        return new SyncResourceState(
                Long.toString(collection.getId()),
                collection.getCollectionId(),
                name,
                SyncResourceState.Type.COLLECTION,
                resourceState(collection),
                collection.getDocumentsSyncedAt(),
                itemCount,
                // One count class per collection; its watermark is the documents' own last-synced time.
                List.of(new SyncResourceCount(
                        SyncResourceCount.KEY_DOCUMENTS, "Documents", itemCount, collection.getDocumentsSyncedAt())),
                collection.getDocumentsUpstream() == null
                        ? null
                        : collection.getDocumentsUpstream().longValue(),
                collection.getLastSyncError(),
                null,
                null);
    }

    /** A mirror state other than {@code ENABLED} takes priority: the sync status of such a collection says nothing. */
    private static String resourceState(OutlineCollection collection) {
        return (collection.isEnabled() ? collection.getSyncStatus() : collection.getState()).name();
    }
}
