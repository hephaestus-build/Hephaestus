package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What Git signs in with at the server of a connection. Only Git can use it: no method gives the token, and no text of
 * it shows one.
 */
@SourceControlContract
@FunctionalInterface
@NamedInterface(name = "provider", propagate = false)
public interface GitCredential {
    /**
     * Null when the connection has nothing to sign in with, which still reads public repositories: a GitHub App on a
     * server where no App is configured.
     */
    @Nullable
    CredentialsProvider signIn();
}
