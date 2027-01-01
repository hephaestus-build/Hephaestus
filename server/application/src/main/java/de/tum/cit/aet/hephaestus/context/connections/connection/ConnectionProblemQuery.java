package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What a {@link ConnectionProblemChangedEvent} means now, for a listener that acts on it later. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionProblemQuery {
    /** A connection with no reports means recovery. A deliberate disconnect removes the connection from the list. */
    @NamedInterface(name = "connection", propagate = false)
    record AnnouncedConnection(long connectionId, IntegrationKind kind, List<Report> reports) {}

    @NamedInterface(name = "connection", propagate = false)
    record Report(
            ConnectionProblemType type,
            ConnectionProblemAction action,
            long revision,
            @Nullable Instant since) {
        /** Match Notice.report in Delivery. Only an unreadable credential uses its timestamp in place of a revision. */
        public Report repairKey() {
            return type == ConnectionProblemType.CREDENTIAL_UNREADABLE
                    ? this
                    : new Report(type, action, revision, null);
        }
    }

    /**
     * Shares the active workspace and its connections until commit. Empty for an inactive workspace.
     * Call from a fresh transaction, before taking any connection lock.
     */
    Optional<List<AnnouncedConnection>> holdAnnounced(long workspaceId);

    /** Current instructions by connection and {@link Report#repairKey()}. A stored notice can outlive its repair. */
    Map<Long, Map<Report, String>> repairs(long workspaceId);

    /**
     * Whether the connection still has the reported problem, or still does not have it after its end. For a connection
     * that ended, only the report that its provider ended it stays current, until the tool is connected again.
     */
    boolean isCurrent(ConnectionProblemChangedEvent event);

    /** What ends the reported problem. It also answers for a connection that the provider ended. */
    Optional<ConnectionProblemAction> findAction(ConnectionProblemChangedEvent event);
}
