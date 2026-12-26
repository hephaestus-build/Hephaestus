package de.tum.cit.aet.hephaestus.work.scm.domain.workdir;

import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.io.Serial;
import java.util.Objects;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.jspecify.annotations.Nullable;

/** The authorized upstream could not supply Git objects. Local storage failures stay distinct. */
public final class RepositoryFetchException extends GitRepositoryManager.GitOperationException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final GitRefusal.@Nullable Reason refusal;

    public RepositoryFetchException(GitAPIException cause, boolean refused) {
        this(
                refused ? "The Git server refused the fetch" : "Repository Git transport is unavailable",
                cause,
                refused ? GitRefusal.Reason.UNKNOWN : null);
    }

    RepositoryFetchException(String message, Throwable cause) {
        this(message, cause, null);
    }

    /** The same refusal with its reason. The cause stays what Git reported. */
    RepositoryFetchException(RepositoryFetchException refused, GitRefusal.Reason reason) {
        this("The Git server refused the fetch: " + reason, Objects.requireNonNull(refused.getCause()), reason);
    }

    private RepositoryFetchException(String message, Throwable cause, GitRefusal.@Nullable Reason refusal) {
        super(message, cause);
        this.refusal = refusal;
    }

    /**
     * What a capture throws for this failure. A server can fetch with a cached token when the provider suspends the
     * access. The work is then not ready, and its reader waits. Without a suspension the failure stays what it is.
     *
     * @param providerSuspended whether the provider suspends the access now, asked after the fetch failed
     */
    public RuntimeException toCaptureFailure(boolean providerSuspended) {
        return providerSuspended
                ? new ItemCaptureException(
                        ItemCaptureCode.SOURCE_NOT_READY, "The provider suspends access to the repository", this)
                : this;
    }

    /** Null when the server did not refuse the fetch: it did not answer, or answered with a fault. */
    public GitRefusal.@Nullable Reason refusal() {
        return refusal;
    }
}
