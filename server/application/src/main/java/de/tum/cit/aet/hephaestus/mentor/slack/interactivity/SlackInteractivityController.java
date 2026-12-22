package de.tum.cit.aet.hephaestus.mentor.slack.interactivity;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackSignatureVerifier;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Slack Interactivity Request URL. The local change commits before the transport acknowledgement. The queued
 * withdrawal confirmation waits for the journal copy, so Slack's transport deadline does not depend on the bucket.
 *
 * <p>Server role only: the consent and vote handling it commits synchronously lives there. The edge routes this one
 * path to the server, while every other {@code /webhooks/**} delivery, Slack Events included, stays on the webhook
 * role and its durable provider inbox publication.
 */
@Hidden // inbound Slack webhook receiver — not part of the webapp API surface; excluded from the OpenAPI client
@RestController
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackInteractivityController {

    private static final Logger log = LoggerFactory.getLogger(SlackInteractivityController.class);

    private final SlackSignatureVerifier verifier;
    private final SlackRequestReplayGuard replayGuard;
    private final SlackInteractivityHandler handler;
    private final ObjectMapper objectMapper;

    public SlackInteractivityController(
            SlackSignatureVerifier verifier,
            SlackRequestReplayGuard replayGuard,
            SlackInteractivityHandler handler,
            ObjectMapper objectMapper) {
        this.verifier = verifier;
        this.replayGuard = replayGuard;
        this.handler = handler;
        this.objectMapper = objectMapper;
    }

    @RateLimitExempt(
            reason = "a signature or route credential is checked before any work, and a refused provider event can be"
                    + " lost")
    @PostMapping(value = "/webhooks/slack/interactivity")
    @PreAuthorize("permitAll()")
    public ResponseEntity<String> interactivity(
            @RequestBody(required = false) byte[] rawBody,
            @RequestHeader HttpHeaders headers,
            HttpServletRequest request) {
        return interactivity(rawBodyFrom(request, rawBody), headers);
    }

    ResponseEntity<String> interactivity(byte[] rawBody, HttpHeaders headers) {
        if (rawBody == null) {
            return ResponseEntity.badRequest().build();
        }
        String timestamp = headers.getFirst("X-Slack-Request-Timestamp");
        String signature = headers.getFirst("X-Slack-Signature");
        SlackSignatureVerifier.Verification verification =
                verifier.check(timestamp, signature, rawBody, Instant.now().getEpochSecond());
        if (verification.status() != SlackSignatureVerifier.Verification.Status.VALID) {
            log.warn(
                    "Slack interactivity rejected: status={}, driftSeconds={}",
                    verification.status(),
                    verification.driftSeconds());
            return ResponseEntity.status(401).build();
        }
        String payloadJson = extractPayload(new String(rawBody, StandardCharsets.UTF_8));
        if (payloadJson.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        final JsonNode payload;
        try {
            payload = objectMapper.readTree(payloadJson);
        } catch (Exception e) {
            return ResponseEntity.badRequest().build();
        }

        String type = payload.path("type").asString("");
        boolean repeatedRequest = !replayGuard.claim(Objects.requireNonNull(signature));
        try {
            dispatch(
                    type,
                    payload,
                    Instant.ofEpochSecond(Long.parseLong(Objects.requireNonNull(timestamp))),
                    repeatedRequest);
        } catch (RuntimeException e) {
            // The class only: the message of a failure here can quote the member's payload or a provider response.
            log.warn(
                    "slack.interactivity: failed to handle payload type {}: {}",
                    type,
                    e.getClass().getSimpleName());
            return ResponseEntity.status(500).build();
        }
        return ResponseEntity.ok().build();
    }

    private static byte[] rawBodyFrom(HttpServletRequest request, byte[] fallback) {
        Object rawBody = request.getAttribute(SlackInteractivityRawBodyFilter.RAW_BODY_ATTRIBUTE);
        if (rawBody instanceof byte[] bytes && bytes.length > 0) {
            return bytes;
        }
        return fallback;
    }

    private void dispatch(String type, JsonNode payload, Instant signedAt, boolean repeatedRequest) {
        switch (type) {
            case "block_actions" -> handler.handleBlockActions(payload, signedAt, repeatedRequest);
            default -> log.debug("slack.interactivity: ignoring payload type {}", type);
        }
    }

    static String extractPayload(String body) {
        for (String pair : body.split("&", -1)) {
            int eq = pair.indexOf('=');
            if (eq > 0 && "payload".equals(pair.substring(0, eq))) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return "";
    }
}
