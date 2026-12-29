package de.tum.cit.aet.hephaestus.connections.contract.github;

import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One page of a packaged query. Only the reader interprets the returned data. */
public interface GitHubContent {
    enum DocumentName {
        GetRepositoryLabels,
        GetRepositoryMilestones
    }

    record Arguments(String owner, String name, @Nullable String after) {}

    enum Waiter {
        SYNC
    }

    sealed interface Answer {}

    record Data(String text, List<Gap> unanswered) implements Answer {}

    record Gap(String path, Reason reason) {}

    record Failed(Reason reason) implements Answer {}

    sealed interface Reason {}

    record Missing(long installationId) implements Reason {}

    record Refused(long installationId) implements Reason {}

    record Wait(Instant until) implements Reason {}

    /** A refusal of the request, distinct from a field that the query cannot read. */
    record Denied(boolean credential) implements Reason {}

    enum Failure implements Reason {
        ENDED,
        FORBIDDEN,
        AUTH_ERROR,
        NOT_FOUND,
        RETRYABLE,
        CLIENT_ERROR,
        UNAVAILABLE,
        INVALID
    }

    Answer read(Grant grant, DocumentName document, Arguments arguments, Waiter whoWaits);
}
