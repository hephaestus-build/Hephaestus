package de.tum.cit.aet.hephaestus.work.scm.domain.common.exception;

import de.tum.cit.aet.hephaestus.connections.api.InstallationNotFoundException;
import java.io.Serial;

/**
 * The connection that authorized a read ended before its answer was stored: a disconnect, a reconnect, a new credential,
 * or a workspace that is no longer active. The answer is discarded.
 *
 * <p>Not a failure of the provider and not retryable with the same read. The caller ends its sync, as it does for
 * {@link InstallationNotFoundException}. A later sync reads with the connection of that time. A GitLab delivery fails with
 * it, and the inbox delivers the event again for a new read.
 */
public class ConnectionEndedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ConnectionEndedException(long workspaceId) {
        super("The connection that authorized the read ended: workspaceId=" + workspaceId);
    }
}
