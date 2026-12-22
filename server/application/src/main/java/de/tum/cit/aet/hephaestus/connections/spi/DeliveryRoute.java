package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * How the deliveries of one provider find their connections. An adapter that receives deliveries registers one bean,
 * and leaves it out while the instance does not enable the adapter: its deliveries then reach no connection.
 */
public interface DeliveryRoute {
    IntegrationKind kind();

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
    Set<String> filters(ConnectionView connection, Admitted workspace);

    /**
     * Whether the locked connection is the one that the signature check named. Compare only the route keys of
     * {@code ProviderEvent}, which the server sets after that check: the other headers come from the request.
     *
     * @param headers the headers that the inbox stores with the delivery
     */
    boolean matches(ConnectionConfig config, long workspaceId, Map<String, String> headers);
}
