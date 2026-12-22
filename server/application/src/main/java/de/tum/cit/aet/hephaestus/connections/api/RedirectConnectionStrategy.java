package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * A connection that a person confirms on the provider's site. The provider sends the browser back to {@code
 * /oauth/callback/{kind}}, and only an adapter with this strategy has that address.
 */
public interface RedirectConnectionStrategy extends ConnectionStrategy {
    /** Completes the connection from the parameters that the provider added to the callback. */
    ConnectFinalization finalizeConnect(ConnectionTarget target, Map<String, String> callbackParams);

    /**
     * Stores the connection of a verified callback, in the transaction that completes it. The caller holds the copy
     * fence and no workspace or connection row. An adapter whose provider also reports the instance takes its locks and
     * writes its own records around {@code connection}.
     *
     * @param connection stores and activates the connection
     */
    default <T> T complete(long workspaceId, ConnectFinalization.Completed verified, Supplier<T> connection) {
        return connection.get();
    }

    /**
     * Where a callback carrying no state goes when it is the provider ending a flow started on its own site rather
     * than from a workspace: a path in the application, such as {@code /} for home. It connects nothing, so the
     * callback sends the person there instead of reporting a failure. Empty when the callback is not one.
     */
    default Optional<String> providerInitiatedLanding(Map<String, String> callbackParams) {
        return Optional.empty();
    }

    /**
     * What the provider calls the thing that a connection holds there, such as {@code Slack workspace}. One Hephaestus
     * workspace at a time holds it with an active connection. A new tool needs a unique index for that.
     */
    String instanceNoun();

    /**
     * The account at the provider that an unproven callback names, or empty when it names none. It only stops a callback for
     * another instance before the exchange: {@link #finalizeConnect} proves the instance.
     */
    Optional<String> claimedInstance(Map<String, String> callbackParams);

    /**
     * What an active connection stores when a person authorizes it again. Keep each setting of {@code current} that
     * the provider does not know, because {@code verified} has only defaults for it.
     */
    ConnectionConfig reauthorized(ConnectionConfig current, ConnectionConfig verified);

    /**
     * Whether the outcome of a callback opens in the workspace that started it. The page of the integration must then
     * show the outcome. Otherwise a page without a workspace shows it.
     */
    default boolean returnsToWorkspace() {
        return false;
    }
}
