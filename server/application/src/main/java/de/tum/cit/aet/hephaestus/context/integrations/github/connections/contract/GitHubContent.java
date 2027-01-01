package de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract;

import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** One page of a packaged query. Only the reader interprets the returned data. */
public interface GitHubContent {
    record Page(int start, boolean adaptive) {}

    record Arguments(
            Map<String, String> text,
            Map<String, Integer> numbers,
            @Nullable Page first,
            Timeout timeout) {
        public Arguments(Map<String, String> text, Map<String, Integer> numbers, @Nullable Page first) {
            this(text, numbers, first, Timeout.STANDARD);
        }
    }

    enum Waiter {
        SYNC,
        INBOX
    }

    enum Timeout {
        STANDARD,
        EXTENDED
    }

    sealed interface Answer {}

    record Data(String text, List<Gap> unanswered) implements Answer {}

    record Gap(String path, Reason reason) {}

    /** @param path the refused field, empty if GitHub refused the whole query, null if it gave no GraphQL answer */
    record Failed(Reason reason, @Nullable String path) implements Answer {
        public Failed(Reason reason) {
            this(reason, null);
        }
    }

    sealed interface Reason {}

    record Missing(long installationId) implements Reason {}

    record Refused(long installationId) implements Reason {}

    record Wait(Instant until) implements Reason {}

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

    Answer read(Grant grant, String document, Arguments arguments, Waiter whoWaits);
}
