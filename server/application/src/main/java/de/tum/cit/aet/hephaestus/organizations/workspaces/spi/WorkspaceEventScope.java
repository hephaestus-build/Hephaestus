package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Which workspaces a provider event may reach, by their account and the instance's scope filter. */
public interface WorkspaceEventScope {
    /** The workspaces whose account has this login, ignoring case. */
    List<Long> ofAccount(String login);

    /** The workspace, when it is active and inside the instance's workspace scope filter. */
    Optional<Admitted> admitted(long workspaceId);

    /** As {@link #admitted}, and also a paused workspace: only for an event that it handles in that state too. */
    Optional<Admitted> admittedWhilePaused(long workspaceId);

    /** @param accountLogin the provider account of the workspace, null when it has none */
    record Admitted(long workspaceId, @Nullable String accountLogin) {}
}
