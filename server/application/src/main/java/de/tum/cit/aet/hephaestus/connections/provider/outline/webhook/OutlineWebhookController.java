package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.Capability;
import de.tum.cit.aet.hephaestus.connections.provider.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookIngestPipeline;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives an Outline webhook delivery on the route its subscription was registered with. The signing secret is
 * derived from the route ({@link OutlineWebhookSigningSecret}). The receiver records the verified route in
 * {@link OutlineDeliveryRoute#ROUTE} and drops deliveries for subscriptions that registered another route.
 */
@Hidden
@RestController
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineWebhookController implements CapabilityImplementation {

    private static final Logger log = LoggerFactory.getLogger(OutlineWebhookController.class);

    private final WebhookIngestPipeline pipeline;
    private final OutlineWebhookSigningSecret outlineWebhookSigningSecret;
    private final OutlineWebhookSignatureVerifier verifier;
    private final OutlineSubjectKeyDeriver deriver;

    public OutlineWebhookController(
            WebhookIngestPipeline pipeline,
            OutlineWebhookSigningSecret outlineWebhookSigningSecret,
            OutlineWebhookSignatureVerifier verifier,
            OutlineSubjectKeyDeriver deriver) {
        this.pipeline = pipeline;
        this.outlineWebhookSigningSecret = outlineWebhookSigningSecret;
        this.verifier = verifier;
        this.deriver = deriver;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Capability capability() {
        return Capability.WEBHOOK_INGEST;
    }

    @PostMapping(OutlineWebhookUrl.PATH)
    @PreAuthorize("permitAll()")
    public ResponseEntity<?> ingest(@PathVariable String keyId, @PathVariable String routeId, HttpServletRequest req)
            throws IOException {
        byte[] body = req.getInputStream().readAllBytes();
        Map<String, String> headers = WebhookIngestPipeline.readHeaders(req);
        Optional<byte[]> secret = outlineWebhookSigningSecret.signingSecret(keyId, routeId);
        if (secret.isEmpty()) {
            log.warn("Rejected Outline webhook: reason=unknownRoute");
            return WebhookIngestPipeline.problem(HttpStatus.UNAUTHORIZED, "invalid");
        }
        VerificationResult result = verifier.verify(new WebhookRequest(body, headers), secret.get());
        if (!(result instanceof VerificationResult.Verified)) {
            log.warn("Rejected Outline webhook: reason={}", result.getClass().getSimpleName());
            return WebhookIngestPipeline.problem(HttpStatus.UNAUTHORIZED, "invalid");
        }
        return pipeline.publishAuthenticated(
                IntegrationKind.OUTLINE,
                body,
                headers,
                payload -> deriver.deriveSubject(payload, headers),
                deriver.deriveDedupKey(body, headers),
                Map.of(OutlineDeliveryRoute.ROUTE, keyId + "/" + routeId));
    }
}
