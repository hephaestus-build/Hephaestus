package de.tum.cit.aet.hephaestus.connections.outline.client;

import de.tum.cit.aet.hephaestus.connections.outline.client.model.OutlineWebhookSubscription;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "api", propagate = false)
public interface OutlineWebhookClient {
    List<OutlineWebhookSubscription> listWebhookSubscriptions(String serverUrl, String token);

    @Nullable
    String createWebhookSubscription(
            String serverUrl, String token, String name, String deliveryUrl, String signingSecret, List<String> events);

    boolean deleteWebhookSubscription(String serverUrl, String token, String subscriptionId);
}
