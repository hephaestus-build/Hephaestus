package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActions;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineConversation;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;

public final class OutlineTestIntegration {
    private OutlineTestIntegration() {}

    public static Integration<?, ?, Payload, ?> declared(
            Outline source, OutlineDocumentSyncService sync, OutlineDocumentRepository documents) {
        var conversation = new OutlineConversation(documents);
        return new OutlineIntegration(source, sync, conversation, mock(), mock(), mock())
                .outline(new OutlineActions(conversation));
    }
}
