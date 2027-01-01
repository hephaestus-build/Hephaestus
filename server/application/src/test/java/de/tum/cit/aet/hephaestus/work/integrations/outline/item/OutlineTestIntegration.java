package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineActions;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineConversation;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineDocumentSyncService;

public final class OutlineTestIntegration {
    private OutlineTestIntegration() {}

    public static Integration<?, ?, Payload, ?> declared(
            Outline source, OutlineDocumentSyncService sync, OutlineDocumentRepository documents) {
        var conversation = new OutlineConversation(documents);
        return new OutlineIntegration(source, sync, conversation, mock(), mock(), mock())
                .outline(new OutlineActions(conversation));
    }
}
