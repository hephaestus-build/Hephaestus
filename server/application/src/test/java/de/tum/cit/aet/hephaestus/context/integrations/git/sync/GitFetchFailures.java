package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitRefusal;
import org.eclipse.jgit.api.errors.TransportException;

/** Failed fetches for a test that has no Git server. */
public final class GitFetchFailures {
    private GitFetchFailures() {}

    public static RepositoryFetchException refused(GitRefusal.Reason reason) {
        return new RepositoryFetchException(
                new RepositoryFetchException(new TransportException("private upstream"), true), reason);
    }

    public static RepositoryFetchException outage() {
        return new RepositoryFetchException(new TransportException("private upstream"), false);
    }
}
