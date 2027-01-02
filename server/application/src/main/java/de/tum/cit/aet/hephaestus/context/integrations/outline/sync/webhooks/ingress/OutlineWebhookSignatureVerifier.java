package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.webhook.OutlineSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Verifies an inbound Outline webhook delivery against the secret of the route it was posted to
 * ({@link OutlineWebhookSigningSecret}). Outline signs each delivery with
 * {@code HMAC_SHA256(secret, "<timestamp>." + rawBody)} and sends the result in the
 * {@code Outline-Signature: t=<ts>,s=<hex>} header, where {@code t} is epoch <em>milliseconds</em>. This class
 * recomputes the digest over the exact request bytes, compares constant-time, and enforces a
 * ±{@value #MAX_SKEW_SECONDS}s replay window on the timestamp.
 *
 * <p>The verified route goes with the event, so a delivery for a subscription that registered another route reaches no
 * connection.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineWebhookSignatureVerifier implements WebhookSignatureVerifier {

    static final String HEADER_SIGNATURE = "outline-signature";
    private static final String HMAC_ALG = "HmacSHA256";

    /** Outline's replay window; {@code t} is millis, the window is seconds. */
    static final long MAX_SKEW_SECONDS = 300;

    /** What follows {@code /webhooks/outline}: {@code /<keyId>/<routeId>}. */
    private static final Pattern PATH = Pattern.compile("/([^/]+)/([^/]+)");

    private final Clock clock;
    private final OutlineWebhookSigningSecret outlineWebhookSigningSecret;
    private final OutlineSubjectKeyDeriver deriver;

    public OutlineWebhookSignatureVerifier(
            Clock clock, OutlineWebhookSigningSecret outlineWebhookSigningSecret, OutlineSubjectKeyDeriver deriver) {
        this.clock = clock;
        this.outlineWebhookSigningSecret = outlineWebhookSigningSecret;
        this.deriver = deriver;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public VerificationResult verify(WebhookRequest request) {
        Map<String, String> headers = normalizeHeaders(request.headers());
        Optional<ParsedSignature> parsed = parse(headers.get(HEADER_SIGNATURE));
        if (parsed.isEmpty()) {
            return new VerificationResult.MissingSignature();
        }
        ParsedSignature signature = parsed.get();
        var address = PATH.matcher(request.path());
        if (!address.matches()) return new VerificationResult.Invalid("unknown-address");
        Optional<byte[]> secret = outlineWebhookSigningSecret.signingSecret(address.group(1), address.group(2));
        if (secret.isEmpty()) return new VerificationResult.Invalid("unknown-route");

        final long tsMillis;
        try {
            tsMillis = Long.parseLong(signature.timestamp());
        } catch (NumberFormatException e) {
            return new VerificationResult.Invalid("malformed-timestamp");
        }
        long drift = Math.abs(clock.instant().getEpochSecond() - tsMillis / 1000L);
        if (drift > MAX_SKEW_SECONDS) {
            return new VerificationResult.StaleTimestamp(drift);
        }

        final byte[] provided;
        try {
            provided = HexFormat.of().parseHex(signature.signatureHex());
        } catch (IllegalArgumentException e) {
            return new VerificationResult.Invalid("malformed-signature-hex");
        }

        byte[] expected = computeHmac(secret.get(), signature.timestamp(), request.body());
        if (!MessageDigest.isEqual(expected, provided)) {
            return new VerificationResult.Invalid("signature-mismatch");
        }
        String route = address.group(1) + "/" + address.group(2);
        return new VerificationResult.Verified(
                () -> deriver.deriveDedupKey(request.body()),
                payload -> deriver.read(payload, route),
                () -> deriver.contentToStore(request.body()),
                false);
    }

    private static byte[] computeHmac(byte[] secret, String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secret, HMAC_ALG));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    /** The {@code t} (timestamp) / {@code s} (signature) pair parsed out of the header. */
    record ParsedSignature(String timestamp, String signatureHex) {}

    /**
     * Parses {@code Outline-Signature: t=<ts>,s=<hex>} (order- and whitespace-tolerant). Empty when
     * the header is missing or does not carry both fields.
     */
    static Optional<ParsedSignature> parse(@Nullable String header) {
        if (header == null || header.isBlank()) {
            return Optional.empty();
        }
        String timestamp = null;
        String signature = null;
        for (String part : header.split(",", -1)) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if ("t".equals(key)) {
                timestamp = value;
            } else if ("s".equals(key)) {
                signature = value;
            }
        }
        if (timestamp == null || timestamp.isBlank() || signature == null || signature.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new ParsedSignature(timestamp, signature));
    }

    private static Map<String, String> normalizeHeaders(Map<String, String> raw) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : raw.entrySet()) {
            if (e.getKey() != null) {
                out.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue());
            }
        }
        return out;
    }
}
