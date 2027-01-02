package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;

/**
 * Signed, single-use OAuth state-parameter helper.
 *
 * <p>Issued at the start of an OAuth redirect; consumed exactly once at the callback.
 * Default impl signs (HMAC) the payload + an issue timestamp; verifying rejects
 * tokens older than the configured TTL. Prevents CSRF on the OAuth callback path —
 * an attacker cannot fabricate a state that binds to a workspace they don't own.
 */
public interface OAuthStateService extends OAuthStates {
    /** Verifies the state; returns the binding if valid and not expired+used; throws otherwise. */
    ConnectAttempt consume(String state);
}
