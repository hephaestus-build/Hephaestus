package de.tum.cit.aet.hephaestus.connections.provider.slack;

import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Bot;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Purpose;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * The Slack connection that a caller may name in {@link SlackCalls}, and its bot. Nothing here asks Slack. While the
 * workspace is not active, there is none, except for a {@link Purpose} other than {@link Purpose#WORK}.
 */
public interface SlackAccess {
    /** The connection that is active now. */
    Optional<Grant> find(long workspaceId, Purpose purpose);

    /** The same for {@link Purpose#WORK}. */
    default Optional<Grant> find(long workspaceId) {
        return find(workspaceId, Purpose.WORK);
    }

    /** The active connection to this team, if {@code eligible} holds in the same snapshot. */
    Optional<Grant> find(long workspaceId, String teamId, Purpose purpose, BooleanSupplier eligible);

    /** This connection and its verified bot, while it is active for this team. */
    Optional<Bot> findBot(long workspaceId, long connectionId, String teamId, Purpose purpose);

    /** The active connection to this team and its verified bot. */
    Optional<Bot> findBot(long workspaceId, String teamId, Purpose purpose);
}
