package de.tum.cit.aet.hephaestus.connections.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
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
 * Unified webhook ingest controller: {@code POST /webhooks/{kind}} serves each provider whose adapter has a {@link
 * WebhookSignatureVerifier}, and delegates to {@link WebhookIngestPipeline}. GitLab and Outline deliver only to their
 * connection's own route. Slack interactivity stays on {@code /webhooks/slack/interactivity} because
 * Slack configures it as a separate Request URL, and it is served by the server role, which
 * commits the consent change before the ACK; the edge routes that one path there.
 */
@RestController
@ConditionalOnServerRole
public class WebhookController {

    private final WebhookIngestPipeline pipeline;

    public WebhookController(WebhookIngestPipeline pipeline) {
        this.pipeline = pipeline;
    }

    @PostMapping("/webhooks/{kind}")
    @PreAuthorize("permitAll()")
    public ResponseEntity<?> ingest(@PathVariable String kind, HttpServletRequest req) throws IOException {
        return pipeline.servedAt(kind)
                .<ResponseEntity<?>>map(k -> doHandle(k, req))
                .orElseGet(
                        () -> WebhookIngestPipeline.problem(HttpStatus.NOT_FOUND, "unknown integration kind: " + kind));
    }

    private ResponseEntity<?> doHandle(IntegrationKind k, HttpServletRequest req) {
        try {
            return pipeline.handle(k, req);
        } catch (IOException e) {
            return WebhookIngestPipeline.problem(HttpStatus.BAD_REQUEST, "could not read body");
        }
    }
}
