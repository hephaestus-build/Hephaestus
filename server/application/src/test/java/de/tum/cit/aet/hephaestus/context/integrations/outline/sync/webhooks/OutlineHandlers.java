package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class OutlineHandlers {
    private OutlineHandlers() {}

    static OutlineWebhookEventHandler refresh(
            Outline access, OutlineDocumentSyncService sync, OutlineMirrorRetentionService retention) {
        Integration<?, ?, Payload, ?> integration = mock();
        var connect = mock(Integration.Connect.class);
        lenient().when(connect.provider()).thenReturn("outline");
        lenient().when(integration.connect()).thenReturn(connect);
        lenient().when(integration.provider()).thenReturn("outline");
        return new OutlineWebhookEventHandler(
                integration,
                JsonMapper.shared(),
                new PassThroughTransactionTemplate(),
                mock(EventRouter.Routing.class),
                mock(),
                access,
                sync,
                retention,
                mock(OutlineObservations.class));
    }

    /** The handler with real observations, for a test of the whole connection. */
    public static OutlineWebhookEventHandler observing(
            Integration<?, ?, Payload, ?> integration,
            EventRouter.Routing routing,
            ConnectionClients clients,
            Outline access,
            OutlineDocumentSyncService sync,
            OutlineDocumentRepository documents,
            ItemReaders readers) {
        return new OutlineWebhookEventHandler(
                integration,
                JsonMapper.shared(),
                new PassThroughTransactionTemplate(),
                routing,
                clients,
                access,
                sync,
                mock(),
                new OutlineObservations(documents, clients, readers));
    }

    public static Optional<Payload> refreshed(
            OutlineDocumentRepository documents,
            ConnectionClients clients,
            ItemReaders readers,
            Access grant,
            JsonNode event) {
        return new OutlineObservations(documents, clients, readers).refreshed(grant, event);
    }
}
