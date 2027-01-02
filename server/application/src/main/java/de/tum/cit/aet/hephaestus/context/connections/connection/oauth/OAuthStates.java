package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SignedState;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Issues the signed state that a connect flow sends to the provider. The callback accepts it once. */
public interface OAuthStates {
    /** Binds the account that starts the flow. The callback asks again whether it may connect. */
    default SignedState issue(long workspaceId, IntegrationKind kind, long actorAccountId) {
        return issue(workspaceId, kind, actorAccountId, null);
    }

    SignedState issue(long workspaceId, IntegrationKind kind, long actorAccountId, @Nullable UUID appId);
}
