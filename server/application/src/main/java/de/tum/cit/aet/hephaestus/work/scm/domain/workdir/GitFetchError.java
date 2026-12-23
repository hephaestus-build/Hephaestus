package de.tum.cit.aet.hephaestus.work.scm.domain.workdir;

import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.RepositoryFetchException;

/** What an admin reads at a repository when a sync could not fetch it. */
public final class GitFetchError {
    private GitFetchError() {}

    /**
     * @param provider the name of the provider
     * @param rightToGit what the provider calls the right to read a repository with Git
     */
    public static String text(RepositoryFetchException failure, String provider, String rightToGit) {
        return "Could not fetch commits: "
                + switch (failure.refusal()) {
                    case CREDENTIAL -> provider + " refused the credential of this connection";
                    case REPOSITORY -> "this connection has no access to the repository";
                    case GIT_PERMISSION -> "this connection can use the API but not Git. Check " + rightToGit;
                    case UNKNOWN -> provider + " refused the fetch and gave no clear reason. The next sync tries again";
                    case null -> "the fetch did not finish. The next sync tries again";
                };
    }

    /** Whether the next sync fails too, unless somebody changes the connection. */
    public static boolean needsAttention(RepositoryFetchException failure) {
        return failure.refusal() != null && failure.refusal() != GitRefusal.Reason.UNKNOWN;
    }
}
