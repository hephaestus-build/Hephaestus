package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.InPlaceActorPlaces;
import jakarta.persistence.EntityManager;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.JdbcOperations;

/** Visits the workspaces of a unit test. Nothing binds them there, because no row policy exists. */
final class ConnectionsOfOrganizationFixture {
    private ConnectionsOfOrganizationFixture() {}

    /** @param all the workspaces that a visit to the whole organization reaches */
    static ConnectionsOfOrganization organization(ConnectionRepository connections, Long... all) {
        return new ConnectionsOfOrganization(connections, places(all), mock(EntityManager.class));
    }

    static ActorPlaces places(Long... all) {
        var workspaces = List.copyOf(Arrays.asList(all));
        return new InPlaceActorPlaces(mock(
                JdbcOperations.class, call -> call.getMethod().getName().equals("queryForList") ? workspaces : null));
    }
}
