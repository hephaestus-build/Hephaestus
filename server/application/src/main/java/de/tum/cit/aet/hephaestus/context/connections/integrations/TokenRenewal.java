package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AccessToken;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Looks at the stored token of a connection at its provider, and renews it. A provider whose tokens Hephaestus does not
 * renew has no bean of this type.
 *
 * <p>Connection decides when to look, whether the token may be renewed, and what is stored. An implementation sends one
 * request for each call and never repeats it, because a renewal ends the token that it was sent with. An exception counts
 * as a {@link NoAnswer} without a status.
 */
public interface TokenRenewal {
    IntegrationKind kind();

    Rule rule();

    Look look(Token token);

    /** Asks for a new token that is valid until {@code expiresAt}. The one that is sent ends at once. */
    Renewal renew(Token token, LocalDate expiresAt);

    /**
     * @param daysBefore   how many days before its end a token is renewed, or 0 to renew none
     * @param validityDays how long the new token is valid
     * @param longest      how long after the start of a renewal the provider can still work on it, also when the server
     *                     that sent it stopped. A look at the token after that says if the renewal took effect
     */
    record Rule(int daysBefore, int validityDays, Duration longest) {}

    /** The token of a connection as it was before the first request. No later call resolves a newer one. */
    record Token(long workspaceId, ConnectionConfig config, AccessToken credential) {
        @Override
        public String toString() {
            return "Token[workspaceId=" + workspaceId + "]";
        }
    }

    sealed interface Look {
        /**
         * @param expiresAt the last day of the token, or null if it never ends
         * @param issuedToBot as in {@link ConnectionConfig.TokenMetadata}
         */
        record Accepted(
                @Nullable LocalDate expiresAt, @Nullable Boolean issuedToBot) implements Look {}
    }

    sealed interface Renewal {
        record Renewed(AccessToken credential) implements Renewal {
            public Renewed {
                Objects.requireNonNull(credential.expiresAt());
            }

            public LocalDate expiresAt() {
                return LocalDate.ofInstant(Objects.requireNonNull(credential.expiresAt()), ZoneOffset.UTC);
            }

            @Override
            public String toString() {
                return "Renewed[expiresAt=" + expiresAt() + "]";
            }
        }

        /** A limit of the provider stopped the request, so the token that was sent is as it was. */
        record Limited() implements Renewal {}
    }

    /**
     * The provider did not say what was asked. After a renewal, the sent token can have ended all the same.
     *
     * @param refused whether the provider does not accept the token
     * @param status  the HTTP status, for the log
     */
    record NoAnswer(boolean refused, @Nullable Integer status) implements Look, Renewal {}
}
