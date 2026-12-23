package de.tum.cit.aet.hephaestus.connections.webhook;

import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives the deliveries of every provider whose adapter has a {@link WebhookSignatureVerifier}, at {@code
 * /webhooks/{kind}} or below it, and hands them to {@link WebhookIngestPipeline}. Slack interactivity has its own
 * controller at {@code /webhooks/slack/interactivity}: Slack configures it as a separate Request URL, and a click
 * commits the consent change before the answer.
 */
@RestController
@ConditionalOnServerRole
public class WebhookController {

    private final WebhookIngestPipeline pipeline;

    public WebhookController(WebhookIngestPipeline pipeline) {
        this.pipeline = pipeline;
    }

    /** The pattern also matches {@code /webhooks/{kind}} itself, with an empty {@code path}. */
    @PostMapping("/webhooks/{kind}/{*path}")
    @PreAuthorize("permitAll()")
    public ResponseEntity<?> ingest(@PathVariable String kind, @PathVariable String path, HttpServletRequest req) {
        try {
            return pipeline.handle(kind, path, req);
        } catch (IOException e) {
            return WebhookIngestPipeline.problem(HttpStatus.BAD_REQUEST, "could not read body");
        }
    }
}
