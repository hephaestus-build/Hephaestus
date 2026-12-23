package de.tum.cit.aet.hephaestus.connections.provider.github.client;

/** The current token of each installation of the App. The client asks for it before each request. */
public interface InstallationTokens {
    /** Mints a token if there is none that is valid for long enough. */
    String installationToken(long installationId);

    /** GitHub refused {@code token}. The next call mints one, unless another call did so already. */
    void dropToken(long installationId, String token);
}
