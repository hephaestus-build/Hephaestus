package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/** Issues the signed state that a connect flow sends to the provider. The callback accepts it once. */
public interface OAuthStates {
    /** Binds the exact initiating account, or null for a system flow. */
    SignedState issue(long workspaceId, IntegrationKind kind, @Nullable Long actorAccountId);
}
