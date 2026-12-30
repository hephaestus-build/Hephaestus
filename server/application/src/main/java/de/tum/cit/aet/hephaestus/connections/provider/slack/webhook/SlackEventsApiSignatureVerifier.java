package de.tum.cit.aet.hephaestus.connections.provider.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Checks what Slack sends: the events of a team at {@code /webhooks/slack}, and a click on a button of Hephaestus at
 * {@code /webhooks/slack/interactivity}. Slack configures the two addresses apart.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackEventsApiSignatureVerifier implements WebhookSignatureVerifier {

    private static final String CLICKS = "/interactivity";

    private static final String HEADER_TIMESTAMP = "X-Slack-Request-Timestamp";
    private static final String HEADER_SIGNATURE = "X-Slack-Signature";

    private final SlackSignatureVerifier signatureVerifier;
    private final ObjectMapper objectMapper;
    private final SlackSubjectKeyDeriver deriver;

    public SlackEventsApiSignatureVerifier(
            SlackSignatureVerifier signatureVerifier, ObjectMapper objectMapper, SlackSubjectKeyDeriver deriver) {
        this.signatureVerifier = signatureVerifier;
        this.objectMapper = objectMapper;
        this.deriver = deriver;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public VerificationResult verify(WebhookRequest request) {
        boolean click = CLICKS.equals(request.path());
        if (!click && !request.path().isEmpty()) return new VerificationResult.Invalid("unknown-address");
        SlackSignatureVerifier.Verification verification = signatureVerifier.check(
                header(request.headers(), HEADER_TIMESTAMP),
                header(request.headers(), HEADER_SIGNATURE),
                request.body(),
                Instant.now().getEpochSecond());
        return switch (verification.status()) {
            case VALID -> click ? verifiedClick(request.body()) : verifiedEnvelope(request.body());
            case MISSING_SIGNATURE -> new VerificationResult.MissingSignature();
            case STALE_TIMESTAMP -> new VerificationResult.StaleTimestamp(verification.driftSeconds());
            case INVALID -> new VerificationResult.Invalid("slack-signature-mismatch");
        };
    }

    private VerificationResult verifiedEnvelope(byte[] body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            // The signature is good. The pipeline refuses the body, so it does not count as a refused signature.
            return verified(body);
        }
        if ("url_verification".equals(root.path("type").asString(""))) {
            return new VerificationResult.RespondImmediately(
                    200,
                    "text/plain; charset=utf-8",
                    root.path("challenge").asString("").getBytes(StandardCharsets.UTF_8));
        }
        // The inbox derives its subject and any failure record from this envelope. An invalidation
        // needs
        // neither a reactor nor a file body, even while the channel handler is disabled.
        var event = root.path("event");
        String type = event.path("type").asString("");
        if (type.startsWith("reaction_") || type.startsWith("file_")) {
            var reduced = objectMapper.createObjectNode().put("team_id", SlackSubjectKeyDeriver.teamId(root));
            var notice = reduced.putObject("event").put("type", type);
            var item = event.path("item");
            if (type.startsWith("reaction_")
                    && "message".equals(item.path("type").asString(""))) {
                notice.putObject("item")
                        .put("channel", item.path("channel").asString(""))
                        .put("ts", item.path("ts").asString(""));
            } else if (type.startsWith("file_")) {
                notice.put(
                        "file_id",
                        event.path("file_id")
                                .asString(event.path("file").path("id").asString("")));
            }
            return new VerificationResult.Verified(
                    () -> deriver.deriveDedupKey(body),
                    deriver::read,
                    () -> objectMapper.writeValueAsBytes(reduced),
                    false);
        }
        return verified(body);
    }

    /** Slack sends a click as a form with the JSON in the field {@code payload}, and wants 200. */
    private VerificationResult.Verified verifiedClick(byte[] form) {
        byte[] click = payload(new String(form, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
        return new VerificationResult.Verified(
                () -> deriver.deriveClickKey(click), deriver::readClick, () -> click, true);
    }

    private static String payload(String form) {
        for (String field : form.split("&", -1)) {
            if (field.startsWith("payload=")) {
                try {
                    return URLDecoder.decode(field.substring("payload=".length()), StandardCharsets.UTF_8);
                } catch (IllegalArgumentException malformed) {
                    // The signature is good. The pipeline refuses the empty content.
                    return "";
                }
            }
        }
        return "";
    }

    private VerificationResult.Verified verified(byte[] body) {
        return new VerificationResult.Verified(() -> deriver.deriveDedupKey(body), deriver::read);
    }

    private static @Nullable String header(@Nullable Map<String, String> headers, String name) {
        if (headers == null) {
            return null;
        }
        String direct = headers.get(name);
        if (direct != null) {
            return direct;
        }
        for (var entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
