package de.tum.cit.aet.hephaestus.mentor.slack.events;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SigningSecrets;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Verifies Slack's v0 request signatures with the app signing secret, and with the previous one until the end time of a
 * rotation: Events API deliveries before they are published, and interactivity requests, whose consent changes commit
 * before Slack is acknowledged.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackSignatureVerifier {

    private static final long MAX_SKEW_SECONDS = 300;
    private static final String HMAC_ALG = "HmacSHA256";

    private final SigningSecrets signingSecrets;

    public SlackSignatureVerifier(
            @Value("${hephaestus.integration.slack.signing-secret:}") String signingSecret,
            @Value("${hephaestus.integration.slack.previous-signing-secret:}") String previousSigningSecret,
            @Value("${hephaestus.integration.slack.previous-signing-secret-until:}") String previousSigningSecretUntil,
            Clock clock) {
        if (signingSecret.isBlank()) {
            throw new IllegalStateException(
                    "Slack integration is enabled but hephaestus.integration.slack.signing-secret is blank");
        }
        this.signingSecrets = new SigningSecrets(
                "HEPHAESTUS_INTEGRATION_SLACK_PREVIOUS_SIGNING_SECRET",
                signingSecret,
                previousSigningSecret,
                previousSigningSecretUntil,
                clock);
    }

    public Verification check(
            @Nullable String timestamp, @Nullable String signature, byte @Nullable [] rawBody, long nowEpochSeconds) {
        if (timestamp == null || signature == null || rawBody == null) {
            return Verification.missingSignature();
        }
        final long ts;
        try {
            ts = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException e) {
            return Verification.invalid();
        }
        long driftSeconds = Math.abs(nowEpochSeconds - ts);
        if (driftSeconds > MAX_SKEW_SECONDS) {
            return Verification.staleTimestamp(driftSeconds);
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            byte[] header = signature.getBytes(StandardCharsets.UTF_8);
            boolean valid = false;
            for (byte[] secret : signingSecrets.accepted()) {
                mac.init(new SecretKeySpec(secret, HMAC_ALG));
                mac.update(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
                String expected = "v0=" + HexFormat.of().formatHex(mac.doFinal(rawBody));
                // No early exit: the response time must not tell which secret signed the request.
                valid |= MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), header);
            }
            return valid ? Verification.valid() : Verification.invalid();
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    public boolean verify(
            @Nullable String timestamp, @Nullable String signature, byte @Nullable [] rawBody, long nowEpochSeconds) {
        return check(timestamp, signature, rawBody, nowEpochSeconds).status() == Verification.Status.VALID;
    }

    public record Verification(Status status, long driftSeconds) {
        public enum Status {
            VALID,
            MISSING_SIGNATURE,
            STALE_TIMESTAMP,
            INVALID,
        }

        static Verification valid() {
            return new Verification(Status.VALID, 0);
        }

        static Verification missingSignature() {
            return new Verification(Status.MISSING_SIGNATURE, 0);
        }

        static Verification staleTimestamp(long driftSeconds) {
            return new Verification(Status.STALE_TIMESTAMP, driftSeconds);
        }

        static Verification invalid() {
            return new Verification(Status.INVALID, 0);
        }
    }
}
