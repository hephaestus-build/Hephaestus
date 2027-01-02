package de.tum.cit.aet.hephaestus.context.integrations.outline.declaration;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActions;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineConversation;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineReadFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;

final class OutlineTestIntegration {
    private OutlineTestIntegration() {}

    static Integration<?, ?, Payload, ?> declared(
            Outline source, OutlineDocumentSyncService sync, OutlineDocumentRepository documents) {
        var conversation = new OutlineConversation(documents);
        return new OutlineIntegration(source, sync, OutlineReadFixture.of(conversation), mock())
                .outline(new OutlineActions(conversation));
    }
}
