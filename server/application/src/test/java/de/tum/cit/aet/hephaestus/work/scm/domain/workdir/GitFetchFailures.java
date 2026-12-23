package de.tum.cit.aet.hephaestus.work.scm.domain.workdir;

import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.RepositoryFetchException;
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
