package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Verifies the deliveries that a provider sends to {@code /webhooks/{kind}} or to an address below it. The controller
 * serves exactly the providers whose adapter has this bean. The {@link ConnectableTool} of the provider names the
 * addresses, because the ingress chain opens no other.
 *
 * <p>Only the address may select the signing key. Never look up a team or workspace from an unsigned body.
 */
public interface WebhookSignatureVerifier {
    IntegrationKind kind();

    /**
     * Whether {@link #verify} reads the signing key from the database. Row security then needs the organization before
     * the check. Every other verifier runs without one, so a refused delivery costs no database work.
     */
    default boolean readsStoredKey() {
        return false;
    }

    /** Refuses each address below {@code /webhooks/{kind}} at which the provider does not deliver. */
    VerificationResult verify(WebhookRequest request);

    /**
     * @param path what follows {@code /webhooks/{kind}} in the address, with its leading slash. Empty at that address
     *     itself.
     * @param query the query of the address as the provider sent it, or {@code null} without one
     */
    @SuppressWarnings("ArrayRecordComponent") // raw webhook body; never compared, hashed or printed
    record WebhookRequest(String path, @Nullable String query, byte[] body, Map<String, String> headers) {
        /** Only the names of the headers, and no address: a provider can send its secret in a header or in the address. */
        @Override
        public String toString() {
            return "WebhookRequest[body=" + body.length + " bytes, headers=" + headers.keySet() + "]";
        }
    }

    sealed interface VerificationResult
            permits VerificationResult.Verified,
                    VerificationResult.Invalid,
                    VerificationResult.EarlierVersion,
                    VerificationResult.MissingSignature,
                    VerificationResult.StaleTimestamp,
                    VerificationResult.RespondImmediately {
        /**
         * The check proved who sent the delivery. The payload is read only after the check.
         *
         * @param deliveryKey the same for each repetition of one delivery, so the inbox stores it once
         * @param event what the adapter reads in the payload. It throws {@link IllegalArgumentException} for a payload
         *     that this sender cannot have sent.
         * @param content the JSON that the inbox stores as the event and that {@code event} reads, or {@code null} when it
         *     is the body itself
         * @param bareAnswer whether the provider needs 200 without a body instead of 202 with the status
         */
        record Verified(
                Supplier<String> deliveryKey,
                Function<JsonNode, VerifiedEvent> event,
                @Nullable Supplier<byte[]> content,
                boolean bareAnswer)
                implements VerificationResult {
            public Verified(Supplier<String> deliveryKey, Function<JsonNode, VerifiedEvent> event) {
                this(deliveryKey, event, null, false);
            }
        }

        /**
         * Authentication failed. {@code reason} is for server-side logs only — the pipeline
         * MUST NOT echo it in the HTTP response (side-channel for attacker probing).
         */
        record Invalid(String reason) implements VerificationResult {}

        /**
         * This instance signed the delivery's token for a webhook of an earlier version, which it no longer accepts and
         * replaces by itself. The sender gets the answer of {@link Invalid}. The count is a separate one, because nobody
         * has to act.
         */
        record EarlierVersion() implements VerificationResult {}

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
