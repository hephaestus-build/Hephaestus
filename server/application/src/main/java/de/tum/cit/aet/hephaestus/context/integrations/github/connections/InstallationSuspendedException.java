package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import java.io.Serial;

/**
 * Thrown when attempting to use a suspended GitHub App installation.
 * This is a non-retryable error - the installation must be unsuspended before any API calls can succeed.
 */
public class InstallationSuspendedException extends InstallationRefusedException {

    @Serial
    private static final long serialVersionUID = 1L;

    public InstallationSuspendedException(long installationId, Throwable cause) {
        super(
                installationId,
                "Installation " + installationId + " is suspended. Check the installation on GitHub.",
                cause);
    }
}
