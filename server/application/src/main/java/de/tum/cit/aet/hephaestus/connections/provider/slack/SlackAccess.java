package de.tum.cit.aet.hephaestus.connections.provider.slack;

import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Bot;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * The Slack connection that a caller may name in {@link SlackCalls}, and its bot. Nothing here asks Slack. While the
 * workspace is not active, there is none, except for a {@link ConnectionPurpose} that Slack allows then.
 */
public interface SlackAccess {
    /** The connection that is active now. */
    Optional<Grant> find(long workspaceId, ConnectionPurpose purpose);

    /** The same for {@link ConnectionPurpose#WORK}. */
    default Optional<Grant> find(long workspaceId) {
        return find(workspaceId, ConnectionPurpose.WORK);
    }

    /** The active connection to this team, if {@code eligible} holds in the same snapshot. */
    Optional<Grant> find(long workspaceId, String teamId, ConnectionPurpose purpose, BooleanSupplier eligible);

    /** This connection and its verified bot, while it is active for this team. */
    Optional<Bot> findBot(long workspaceId, long connectionId, String teamId, ConnectionPurpose purpose);

    /** The active connection to this team and its verified bot. */
    Optional<Bot> findBot(long workspaceId, String teamId, ConnectionPurpose purpose);
}
