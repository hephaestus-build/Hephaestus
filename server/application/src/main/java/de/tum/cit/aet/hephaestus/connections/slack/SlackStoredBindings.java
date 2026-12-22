package de.tum.cit.aet.hephaestus.connections.slack;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.modulith.NamedInterface;

/**
 * The Slack data that stays stored after Slack removed the connection, until its erasure or a reconnect. It serves only
 * the erasure, the retention and the changes of stored data. New content uses {@link SlackBindings}.
 */
@NamedInterface(name = "api", propagate = false)
public interface SlackStoredBindings extends SlackBindings {
    /** The team of the active connection, else of the removed one whose data is still stored. */
    Optional<String> findStoredTeamId(long workspaceId);

    /**
     * When Slack removed the connection whose data is still stored. Until a reconnect or the erasure, only a request of
     * the person whom the data is about can use it. Empty while no such connection exists.
     */
    Optional<Instant> removedAt(long workspaceId);

    /**
     * The workspace that keeps the data of a removed connection of the team until its erasure. Only a change to stored
     * data, such as a deletion that Slack sent before the removal, may use it; new content needs an active connection.
     */
    Optional<Long> resolveRemovedWorkspaceId(String teamId);

    /** The workspaces that keep the data of a removed connection until its erasure. */
    List<Long> findRemovedWorkspaceIds();

    /**
     * Runs {@code work}, which changes stored data only, while the workspace stores the team's data: its connection is
     * ACTIVE, or it was removed and its erasure date has not come.
     *
     * @return what {@code work} returned; empty when the data is gone
     */
    <T> Optional<T> whileStored(long workspaceId, String teamId, Supplier<T> work);
}
