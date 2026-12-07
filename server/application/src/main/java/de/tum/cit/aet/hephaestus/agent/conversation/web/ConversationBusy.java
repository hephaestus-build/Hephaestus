package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import java.sql.SQLException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** A writer that holds the conversation's guard makes a request busy, never refused. */
final class ConversationBusy {
    private static final String DETAIL = "Hephaestus is busy with this conversation. Try again in a moment.";

    private ConversationBusy() {}

    /** Runs the work, and answers busy when it waited past the lock timeout for the conversation's guard. */
    static <T> T orBusy(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException failure) {
            if (NestedExceptionUtils.getMostSpecificCause(failure) instanceof SQLException sql
                    && "55P03".equals(sql.getSQLState())) throw busy(failure);
            throw failure;
        }
    }

    static ErrorResponseException busy(@Nullable Throwable cause) {
        HttpStatus status = HttpStatus.SERVICE_UNAVAILABLE;
        var problem = ProblemType.CONVERSATION_BUSY.problem(status, "Conversation busy", DETAIL);
        var failure = new ErrorResponseException(status, problem, cause);
        failure.getHeaders().set(HttpHeaders.RETRY_AFTER, "2");
        return failure;
    }
}
