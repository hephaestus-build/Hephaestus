package de.tum.cit.aet.hephaestus.context.integrations.outline.declaration;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Document;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Listing;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActions;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineParts.Scope;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OutlineIntegration implements Integration.Connect, IntegrationSync<Document, Listing> {
    private final Outline sources;
    private final OutlineDocumentSyncService sync;
    private final WorkRead<Scope> reader;
    private final OutlineCollectionRepository collections;

    @Value("${hephaestus.integration.outline.sync.cron}")
    private String cron;

    @Override
    public String schedule() {
        return cron;
    }

    @Override
    public boolean sourcesWait(Receiver receiver) {
        return collections.existsWaiting(receiver.workspaceId(), receiver.connectionId());
    }

    @Bean
    public Integration<Document, Listing, OutlineWebhookEvents.Payload, Scope> outline(OutlineActions actions) {
        return new Integration<>(this, reader, this, Scope::new, new OutlineWebhookEvents(), actions.declarations());
    }

    @Override
    public String provider() {
        return "outline";
    }

    @Override
    public Integration.Server inspect(ConnectionClient client) {
        return client.send(OutlineRequests.AUTH, client.receiver());
    }

    @Override
    public Set<Read<?, ?>> reads() {
        return OutlineRequests.READS;
    }

    @Override
    public void sync(SyncRun<Document, Listing> run) {
        var receiver = run.receiver();
        var principal = run.client().principal();
        var grant = sources.access(receiver.workspaceId(), receiver.connectionId())
                .filter(g ->
                        provider().equals(principal.integration()) && g.teamId().equals(principal.team()))
                .filter(g -> g.grant().lifecycleGeneration() == run.version().lifecycle()
                        && g.grant().credentialGeneration() == run.version().credential())
                .filter(g -> sources.accepts(g, Outline.Check.CURRENT))
                .orElseThrow(SecurityException::new);
        var handle = run.handle();
        switch (run.pass()) {
            case WAITING -> sync.syncPendingCollections(grant, handle);
            // The first pass cannot infer deletion from a document that it has not listed yet.
            case FULL ->
                sync.syncWorkspace(
                        grant,
                        handle,
                        handle.firstRead() ? SyncJobType.INITIAL : SyncJobType.RECONCILIATION,
                        EventSteps.untracked());
            case BACKFILL -> throw new IllegalArgumentException("Outline has no backfill");
        }
        if (handle.isCancellationRequested()) handle.reportCancelled();
    }
}
