package de.tum.cit.aet.hephaestus.context.sync.webhook;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The HTTP settings of the webhook receiver. The secrets of a provider belong to its adapter.
 *
 * <p>Enforced by {@code WebhookPayloadSizeFilter} via {@code Content-Length} header, before Spring buffers the body.
 * Tomcat's {@code max-http-post-size} only caps form bodies, so it can't enforce JSON request size on its own.
 */
@ConfigurationProperties(prefix = "hephaestus.connections.webhook")
public record WebhookProperties(@DefaultValue("26214400") long maxPayloadBytes) {
    public WebhookProperties {
        if (maxPayloadBytes < 1) {
            throw new IllegalArgumentException("max-payload-bytes must be >= 1, got: " + maxPayloadBytes);
        }
    }
}
