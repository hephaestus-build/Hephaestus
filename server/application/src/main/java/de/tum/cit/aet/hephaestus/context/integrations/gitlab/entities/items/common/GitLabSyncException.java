package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailure;
import java.io.Serial;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;

/**
 * Signals that a GitLab GraphQL sync operation received an invalid or unexpected response.
 */
public class GitLabSyncException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public GitLabSyncException(String message) {
        super(message);
    }

    /** A partial answer can carry a server error even when the response handler permits other readers to continue. */
    public static GitLabSyncException unanswered(String message, @Nullable ClientGraphQlResponse response) {
        if (response != null
                && !response.getErrors().isEmpty()
                && ProviderReply.classify(ProviderReply.graphQlSignal(response, null, error -> false), Instant.now())
                        instanceof ProviderReply.Failed failed
                && (failed.kind() == ProviderReply.FailureKind.SERVER
                        || failed.kind() == ProviderReply.FailureKind.TIMEOUT)) {
            return new Temporary(message);
        }
        return new GitLabSyncException(message);
    }

    private static final class Temporary extends GitLabSyncException implements TransientFailure {
        @Serial
        private static final long serialVersionUID = 1L;

        private Temporary(String message) {
            super(message);
        }
    }
}
