package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import java.util.List;
import org.jspecify.annotations.Nullable;

public interface OutlineWebhookClient {
    record Subscription(
            @Nullable String id,
            @Nullable String name,
            @Nullable String url,
            @Nullable Boolean deliversAllEvents) {}

    List<Subscription> listWebhookSubscriptions(String serverUrl, String token);

    @Nullable
    String createWebhookSubscription(
            String serverUrl, String token, String name, String deliveryUrl, String signingSecret, List<String> events);

    boolean deleteWebhookSubscription(String serverUrl, String token, String subscriptionId);
}
