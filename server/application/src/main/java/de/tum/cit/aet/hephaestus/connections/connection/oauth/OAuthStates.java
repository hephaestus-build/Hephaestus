package de.tum.cit.aet.hephaestus.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.SignedState;

/** Issues the signed state that a connect flow sends to the provider. The callback accepts it once. */
public interface OAuthStates {
    /** Binds the account that starts the flow. The callback asks again whether it may connect. */
    SignedState issue(long workspaceId, IntegrationKind kind, long actorAccountId);
}
