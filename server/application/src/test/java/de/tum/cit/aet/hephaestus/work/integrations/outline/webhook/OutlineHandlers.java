package de.tum.cit.aet.hephaestus.work.integrations.outline.webhook;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineMirrorRetentionService;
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
