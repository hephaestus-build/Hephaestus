package de.tum.cit.aet.hephaestus.context.integrations.figma.sync.webhooks.ingress;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.sync.inbox.SubjectParser;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

public final class FigmaWebhookFixture {
    private FigmaWebhookFixture() {}

    public static SubjectParser parser() {
        return new FigmaDeliveries(
                new WebhookRoutingProperties(UUID.randomUUID().toString(), null),
                JsonMapper.builder().build(),
                mock());
    }
}
