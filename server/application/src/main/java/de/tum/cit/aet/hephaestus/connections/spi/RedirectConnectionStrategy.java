package de.tum.cit.aet.hephaestus.connections.spi;

import java.util.Map;
import java.util.Optional;

/**
 * A connection that a person confirms on the provider's site. The provider sends the browser back to {@code
 * /oauth/callback/{kind}}, and only an adapter with this strategy has that address.
 */
public interface RedirectConnectionStrategy extends ConnectionStrategy {
    /** Completes the connection from the parameters that the provider added to the callback. */
    ConnectFinalization finalizeConnect(IntegrationRef ref, Map<String, String> callbackParams);

    /**
     * Where a callback carrying no state goes when it is the provider ending a flow started on its own site rather
     * than from a workspace: a path in the application, such as {@code /} for home. It connects nothing, so the
     * callback sends the person there instead of reporting a failure. Empty when the callback is not one.
     */
    default Optional<String> providerInitiatedLanding(Map<String, String> callbackParams) {
        return Optional.empty();
    }
}
