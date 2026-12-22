package de.tum.cit.aet.hephaestus.connections.slack;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Whether a request really comes from Slack. */
@NamedInterface(name = "api", propagate = false)
public interface SlackRequestSignatures {
    /** Checks Slack's v0 signature over the raw body. The time bounds the replay of an old request. */
    Verification check(
            @Nullable String timestamp, @Nullable String signature, byte @Nullable [] rawBody, long nowEpochSeconds);

    @NamedInterface(name = "api", propagate = false)
    record Verification(Status status, long driftSeconds) {
        @NamedInterface(name = "api", propagate = false)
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
