package de.tum.cit.aet.hephaestus.connections.provider.github.client;

import java.time.Duration;

/** The current token of each installation of the App. The client asks for it before each request. */
public interface InstallationTokens {
    /**
     * Mints a token if there is none that is valid for long enough.
     *
     * @param atMost for the mint, also for one that another caller began
     */
    String installationToken(long installationId, Duration atMost);

    /** GitHub refused {@code token}. The next call mints one, unless another call did so already. */
    void dropToken(long installationId, String token);
}
