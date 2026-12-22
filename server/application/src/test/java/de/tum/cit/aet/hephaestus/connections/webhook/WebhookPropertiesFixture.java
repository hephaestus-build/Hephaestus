package de.tum.cit.aet.hephaestus.connections.webhook;

import org.jspecify.annotations.Nullable;

/** Shipped-shaped {@link WebhookProperties} for tests that care about one field of it. */
public final class WebhookPropertiesFixture {

    private WebhookPropertiesFixture() {}

    public static WebhookProperties properties() {
        return withSigningKeys(null, null);
    }

    public static WebhookProperties withSigningKeys(@Nullable String current, @Nullable String previous) {
        return new WebhookProperties(current, previous, 26_214_400L);
    }
}
