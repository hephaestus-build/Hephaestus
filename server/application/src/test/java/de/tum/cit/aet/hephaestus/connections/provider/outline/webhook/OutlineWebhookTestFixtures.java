package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineClientModels;
import java.util.List;
import java.util.UUID;

/** A working subscription endpoint for content/collection tests; registrar tests own failure cases. */
public final class OutlineWebhookTestFixtures {
    private OutlineWebhookTestFixtures() {}

    public static void acceptsSubscriptions(OutlineWebhookClient client) {
        String id = UUID.randomUUID().toString();
        lenient()
                .when(client.createWebhookSubscription(
                        anyString(), anyString(), anyString(), anyString(), anyString(), anyList()))
                .thenReturn(id);
        lenient()
                .when(client.listWebhookSubscriptions(anyString(), anyString()))
                .thenReturn(List.of(OutlineClientModels.webhookSubscription(
                        id, "Hephaestus", "https://hooks.example.test/webhooks/outline", true, List.of())));
    }
}
