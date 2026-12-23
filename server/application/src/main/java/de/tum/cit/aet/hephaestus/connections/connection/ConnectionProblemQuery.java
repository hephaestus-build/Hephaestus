package de.tum.cit.aet.hephaestus.connections.connection;

import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** What a {@link ConnectionProblemChangedEvent} means now, for a listener that acts on it later. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionProblemQuery {
    /**
     * Whether the connection still has the reported problem, or still does not have it after its end. For a connection
     * that ended, only the report that its provider ended it stays current, until the tool is connected again.
     */
    boolean isCurrent(ConnectionProblemChangedEvent event);

    /** What ends the reported problem. It also answers for a connection that the provider ended. */
    Optional<ConnectionProblemAction> findAction(ConnectionProblemChangedEvent event);
}
