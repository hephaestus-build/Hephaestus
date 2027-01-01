package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.GitOperationException;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitRefusal;
import java.io.Serial;
import java.util.Objects;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.jspecify.annotations.Nullable;

/** The authorized upstream could not supply Git objects. Local storage failures stay distinct. */
public final class RepositoryFetchException extends GitOperationException {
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

    /** Null when the server did not refuse the fetch: it did not answer, or answered with a fault. */
    public GitRefusal.@Nullable Reason refusal() {
        return refusal;
    }
}
