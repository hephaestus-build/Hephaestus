package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventSubscriptions.Subscription;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * How the deliveries of one provider find their connections. An adapter that receives deliveries registers one bean,
 * and leaves it out while the instance does not enable the adapter: its deliveries then reach no connection.
 */
public interface DeliveryRoute {
    IntegrationKind kind();

    /** Where a verified delivery comes from, which decides what it may reach. */
    sealed interface Origin {
        /** The subject names the connections that receive the delivery. */
        record Connections() implements Origin {}

        /**
         * The delivery is about an installation of the tool. It is stored once and for no workspace, because its handler
         * creates, repairs or ends the connection.
         *
         * @param serverUrl the server of the tool, as {@link #serverUrl} gives it for a connection
         */
        record Installation(String serverUrl) implements Origin {}

        /**
         * One installation sent the delivery, and it can reach other connections too. A connection that has the instance
         * key and that {@code sender} accepts must be active.
         */
        record SentBy(String providerAccountId, Predicate<ConnectionConfig> sender) implements Origin {}

        /** Nothing may receive the delivery. The reason is a fixed word for the log and the metric. */
        record Refused(String reason) implements Origin {}
    }

    /**
     * @param headers the headers that the inbox stores with the delivery
     */
    default Origin origin(String subject, Map<String, String> headers) {
        return new Origin.Connections();
    }

    /**
     * The server that the inbox stores with a delivery, exactly as the tool's identities name it. The erasure of a person
     * finds the deliveries of a server by this value, also after the connection is gone.
     */
    default String serverUrl(ConnectionConfig config) {
        return config.sourceNamespace(kind())
                .orElseThrow(() -> new IllegalStateException("An active connection requires its source namespace"))
                .serverUrl();
    }

    /**
     * The subjects of the notices that the tool removed our app or revoked its token, as one regular expression that
     * Java and PostgreSQL read alike. A paused workspace still handles such a notice, because it erases data and never
     * adds any. Null when the tool sends none.
     */
    default @Nullable String removalNotice() {
        return null;
    }

    /**
     * The connections, in any state, that the subject names by a webhook that they store. {@link Optional#empty()} when the
     * subjects of this provider name no webhook: {@link #workspaces} and {@link #filters} then decide.
     *
     * @param headers the headers that the inbox stores with the delivery
     */
    default Optional<List<Subscription>> holders(String subject, Map<String, String> headers) {
        return Optional.empty();
    }

    /**
     * The workspaces that can receive the subject; an empty list when it reaches none. {@link Optional#empty()} when the
     * subjects of this provider name no workspace: {@link #filters} then decides for every connection of this kind.
     */
    default Optional<List<Long>> workspaces(String subject) {
        return Optional.empty();
    }

    /**
     * The subjects that the connection receives, as filters in which {@code *} is one token and a final {@code >} is
     * the rest. The state of the connection does not count: the receiver locks the connection and checks its state.
     */
    default Set<String> filters(ConnectionView connection, Admitted workspace) {
        return Set.of();
    }

    /**
     * Whether the locked connection is the one that the signature check named, and still holds the webhook that sent the
     * delivery: a replaced webhook still signs its deliveries. Compare only the route keys of
     * {@code ProviderEvent}, which the server sets after that check: the other headers come from the request.
     *
     * @param headers the headers that the inbox stores with the delivery
     */
    boolean matches(ConnectionConfig config, WorkspaceConnectionRef connection, Map<String, String> headers);
}
