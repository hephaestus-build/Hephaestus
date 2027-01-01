package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

final class OutlineHandlers {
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
}
