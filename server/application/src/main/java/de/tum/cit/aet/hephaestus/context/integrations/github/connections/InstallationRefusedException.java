package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import java.io.Serial;
import org.jspecify.annotations.Nullable;

/**
 * GitHub gives this App installation no token, and that is neither a limit nor an outage. A repeat alone does not help:
 * someone must change something at GitHub first. {@link InstallationSuspendedException} is the case that has a name.
 */
public class InstallationRefusedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final long installationId;

    public InstallationRefusedException(long installationId, @Nullable Throwable cause) {
        this(
                installationId,
                "GitHub refused a token for installation " + installationId + ". Check the installation on GitHub.",
                cause);
    }

    InstallationRefusedException(long installationId, String message, @Nullable Throwable cause) {
        super(message, cause);
        this.installationId = installationId;
    }

    public long getInstallationId() {
        return installationId;
    }
}
