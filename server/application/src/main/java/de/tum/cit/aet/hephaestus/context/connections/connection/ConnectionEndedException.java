package de.tum.cit.aet.hephaestus.context.connections.connection;

import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/**
 * The connection that authorized a call ended before the call did: a disconnect, a reconnect, a new credential,
 * or a workspace that is no longer active. Nothing more is sent, and an answer is discarded.
 *
 * <p>Not a failure of the provider and not retryable with the same read. The caller ends its sync, as it does for a
 * removed installation. A later sync reads with the connection of that time. A delivery fails with it, and the inbox
 * delivers the event again. Such a failure spends no attempt.
 */
@NamedInterface(name = "connection", propagate = false)
public class ConnectionEndedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ConnectionEndedException(long workspaceId) {
        super("The connection that authorized the call ended: workspaceId=" + workspaceId);
    }
    /** The workspace can resume without changing the connection. */
    public static final class WorkspacePaused extends ConnectionEndedException {
        @Serial
        private static final long serialVersionUID = 1L;

        public WorkspacePaused(long workspaceId) {
            super(workspaceId);
        }
    }
}
