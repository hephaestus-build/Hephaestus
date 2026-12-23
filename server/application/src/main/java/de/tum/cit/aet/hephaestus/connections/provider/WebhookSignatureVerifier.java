package de.tum.cit.aet.hephaestus.connections.provider;

import java.util.Map;

/**
 * Verifies the deliveries that a provider sends to the shared address {@code /webhooks/{kind}}. Its controller serves
 * exactly the providers whose adapter has this bean, and the ingress chain in {@code SecurityConfig} must let the path
 * through. An adapter with its own address implements {@link CapabilityImplementation} on the controller instead.
 */
public interface WebhookSignatureVerifier extends CapabilityImplementation {
    @Override
    default Capability capability() {
        return Capability.WEBHOOK_INGEST;
    }

    VerificationResult verify(WebhookRequest request);

    /** Body + headers. Workspace context is resolved by the verifier itself when needed. */
    @SuppressWarnings("ArrayRecordComponent") // raw webhook body; never compared, hashed or printed
    record WebhookRequest(byte[] body, Map<String, String> headers) {
        /** Only the names of the headers: a provider can send its secret in one. */
        @Override
        public String toString() {
            return "WebhookRequest[body=" + body.length + " bytes, headers=" + headers.keySet() + "]";
        }
    }

    sealed interface VerificationResult
            permits VerificationResult.Verified,
                    VerificationResult.Invalid,
                    VerificationResult.MissingSignature,
                    VerificationResult.StaleTimestamp,
                    VerificationResult.RespondImmediately {
        record Verified() implements VerificationResult {}

        /**
         * Authentication failed. {@code reason} is for server-side logs only — the pipeline
         * MUST NOT echo it in the HTTP response (side-channel for attacker probing).
         */
        record Invalid(String reason) implements VerificationResult {}

        record MissingSignature() implements VerificationResult {}

        /** Replay protection — request timestamp drifted beyond the allowed window. */
        record StaleTimestamp(long driftSeconds) implements VerificationResult {}

        /**
         * Pipeline must respond directly with the given payload — request must NOT be
         * published to provider inbox. Used for Slack {@code url_verification} and Asana's
         * X-Hook-Secret echo.
         */
        @SuppressWarnings("ArrayRecordComponent") // response bytes written verbatim; never compared, hashed or printed
        record RespondImmediately(int statusCode, String contentType, byte[] body, Map<String, String> headers)
                implements VerificationResult {
            public RespondImmediately(int statusCode, String contentType, byte[] body) {
                this(statusCode, contentType, body, Map.of());
            }
        }
    }
}
