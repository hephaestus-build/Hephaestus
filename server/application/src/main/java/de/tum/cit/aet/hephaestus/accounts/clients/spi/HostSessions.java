package de.tum.cit.aet.hephaestus.accounts.clients.spi;

import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An editor host's session (ADR 0175): one person on one install, for every team they belong to. The pairing module
 * opens one when a member's approval is redeemed; the host chain verifies its token at every request.
 */
public interface HostSessions {

    /** The tokens of a new session. They travel only in a response body. */
    record Tokens(String accessToken, Instant accessTokenExpiresAt, String refreshToken, Instant sessionExpiresAt) {
        @Override
        public String toString() {
            return "Tokens[accessToken=***, accessTokenExpiresAt=" + accessTokenExpiresAt
                    + ", refreshToken=***, sessionExpiresAt=" + sessionExpiresAt + "]";
        }
    }

    /**
     * A host token that is valid now: signed by this issuer, for the host audience, not revoked, and of a session that
     * is live and of an editor-host kind. Only scopes granted by both the token and the current kind apply.
     */
    record Verified(UUID sessionId, long accountId, InstalledClientKind kind, List<HostScope> scopes) {}

    /**
     * Opens the session of an approved pairing. The caller holds the account's issuance share lock and the pairing
     * row, so a revocation of the account commits before the session exists or ends it. Empty when the account may not
     * sign in.
     */
    Optional<Tokens> open(
            long accountId, InstalledClientKind kind, String deviceLabel, @Nullable HttpServletRequest request);

    /** The session behind a bearer token, or empty for any token that is not a live editor-host token. */
    Optional<Verified> verify(String bearer);
}
