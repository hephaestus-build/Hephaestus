package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.platform.egress.provider.SourceControlContract;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What Git signs in with at the server of a connection. No text of it shows the token. Give {@link #signIn} to JGit,
 * which alone reads the token from it.
 */
@SourceControlContract
@NamedInterface(name = "integrations", propagate = false)
public interface GitCredential {
    /**
     * Null when the connection has nothing to sign in with, which still reads public repositories: a GitHub App on a
     * server where no App is configured.
     */
    @Nullable
    CredentialsProvider signIn();

    /**
     * Finds out why the Git server refused this credential, with one read of the repository in the provider's API. It
     * calls the provider, so call it with no transaction and no lock.
     */
    GitRefusal afterRefusal();
}
