package de.tum.cit.aet.hephaestus.connections.provider.github;

import java.io.Serial;

/**
 * GitHub gives this App installation no token, and that is neither a limit nor an outage. A repeat alone does not help:
 * someone must change something at GitHub first. {@link InstallationSuspendedException} is the case that has a name.
 */
public class InstallationRefusedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final long installationId;

    public InstallationRefusedException(long installationId, Throwable cause) {
        this(
                installationId,
                "GitHub refused a token for installation " + installationId + ". Check the installation on GitHub.",
                cause);
    }

    InstallationRefusedException(long installationId, String message, Throwable cause) {
        super(message, cause);
        this.installationId = installationId;
    }

    public long getInstallationId() {
        return installationId;
    }
}
