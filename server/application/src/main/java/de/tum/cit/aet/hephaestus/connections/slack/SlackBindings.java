package de.tum.cit.aet.hephaestus.connections.slack;

import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.modulith.NamedInterface;

/** Which workspace owns a Slack team. */
@NamedInterface(name = "spi", propagate = false)
public interface SlackBindings {
    /** A team names a workspace only when exactly one active connection owns it. */
    Optional<Long> resolveWorkspaceId(String teamId);

    /**
     * Runs {@code work} while the workspace's Slack connection is ACTIVE for {@code teamId}, so a disconnect erases
     * what it wrote.
     *
     * @return what {@code work} returned; empty when the connection ended
     */
    <T> Optional<T> whileConnected(long workspaceId, String teamId, Supplier<T> work);
}
