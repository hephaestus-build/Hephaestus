package de.tum.cit.aet.hephaestus.connections.provider.slack;

import org.jspecify.annotations.Nullable;

/** Whether a request really comes from Slack. */
public interface SlackRequestSignatures {
    /** Checks Slack's v0 signature over the raw body. The time bounds the replay of an old request. */
    Verification check(
            @Nullable String timestamp, @Nullable String signature, byte @Nullable [] rawBody, long nowEpochSeconds);

    record Verification(Status status, long driftSeconds) {
        public enum Status {
            VALID,
            MISSING_SIGNATURE,
            STALE_TIMESTAMP,
            INVALID,
        }

        public static Verification valid() {
            return new Verification(Status.VALID, 0);
        }

        public static Verification missingSignature() {
            return new Verification(Status.MISSING_SIGNATURE, 0);
        }

        public static Verification staleTimestamp(long driftSeconds) {
            return new Verification(Status.STALE_TIMESTAMP, driftSeconds);
        }

        public static Verification invalid() {
            return new Verification(Status.INVALID, 0);
        }
    }
}
