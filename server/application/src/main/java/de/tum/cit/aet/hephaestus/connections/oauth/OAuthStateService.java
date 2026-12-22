package de.tum.cit.aet.hephaestus.connections.oauth;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.OAuthStates;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Signed, single-use OAuth state-parameter helper.
 *
 * <p>Issued at the start of an OAuth redirect; consumed exactly once at the callback.
 * Default impl signs (HMAC) the payload + an issue timestamp; verifying rejects
 * tokens older than the configured TTL. Prevents CSRF on the OAuth callback path —
 * an attacker cannot fabricate a state that binds to a workspace they don't own.
 *
 * <p>The {@code actorAccountId} of {@link StateBinding} names the account that started the flow. The vendor redirect
 * arrives unauthenticated, so the callback reads from it whose role to check and whom the history names.
 */
public interface OAuthStateService extends OAuthStates {
    /** Verifies the state; returns the binding if valid and not expired+used; throws otherwise. */
    StateBinding consume(String state);

    /**
     * Decoded payload from a valid state token.
     *
     * <p>{@code actorAccountId} is the authenticated account id of the user that initiated the OAuth flow.
     *
     * <p>{@code connectionId} is the connection that the person reconnects, {@code null} for a first connection.
     * {@code lifecycleGeneration} belongs to it, or without one it is the sum over the workspace's connections of the
     * kind. Each state change raises it, so a changed value means that the workspace moved on after the person started.
     */
    record StateBinding(
            long workspaceId,
            IntegrationKind kind,
            Instant issuedAt,
            long actorAccountId,
            @Nullable Long connectionId,
            long lifecycleGeneration) {
        public StateBinding(long workspaceId, IntegrationKind kind, Instant issuedAt, long actorAccountId) {
            this(workspaceId, kind, issuedAt, actorAccountId, null, 0);
        }
    }
}
