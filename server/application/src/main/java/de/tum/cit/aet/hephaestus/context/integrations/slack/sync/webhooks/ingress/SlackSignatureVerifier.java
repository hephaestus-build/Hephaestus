package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/** Slack signs the timestamp and unmodified HTTP body with a different key for each app. */
public class SlackSignatureVerifier {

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

    private static final long MAX_SKEW_SECONDS = 300;
    private static final String HMAC_ALG = "HmacSHA256";

    private final byte[] secret;

    SlackSignatureVerifier(String secret) {
        if (secret.isBlank()) throw new IllegalArgumentException("The signing key is missing");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    /** The time bounds the replay of an old request. */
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
        if (ts < 0 || driftSeconds > MAX_SKEW_SECONDS) {
            return Verification.staleTimestamp(driftSeconds);
        }
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            byte[] header = signature.getBytes(StandardCharsets.UTF_8);

            mac.init(new SecretKeySpec(secret, HMAC_ALG));
            mac.update(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
            String expected = "v0=" + HexFormat.of().formatHex(mac.doFinal(rawBody));
            boolean valid = MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), header);
            return valid ? Verification.valid() : Verification.invalid();
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    public boolean verify(
            @Nullable String timestamp, @Nullable String signature, byte @Nullable [] rawBody, long nowEpochSeconds) {
        return check(timestamp, signature, rawBody, nowEpochSeconds).status() == Verification.Status.VALID;
    }
}
