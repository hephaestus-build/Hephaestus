package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import java.time.Duration;

/** The current token of each installation of the App. The client asks for it before each request. */
public interface InstallationTokens {
    /**
     * Mints a token if there is none that is valid for long enough. Ask again for each use.
     *
     * @param atMost for the mint, also for one that another caller began
     * @throws InstallationNotFoundException if the installation is gone
     * @throws InstallationRefusedException if GitHub suspended the installation, or refuses it a token for another reason
     */
    String installationToken(long installationId, Duration atMost);

    /** GitHub refused {@code token}. The next call mints one, unless another call did so already. */
    void dropToken(long installationId, String token);
}
