package de.tum.cit.aet.hephaestus.connections.integration.core.connection.api;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionModeConflictException;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.CredentialUnreadableException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * An unreadable credential, or a write the connection's mode cannot take, is a state of the
 * connection, so the answer names it and what clears it; nothing here is a fault of the request or of
 * the server's ability to serve it. Lives beside the connection API rather than in the core advice,
 * which must not depend on integration types. One step before {@code GlobalControllerAdvice} and after
 * every other advice, so a future one more specific than these outranks them.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE - 1)
public class CredentialUnreadableProblemAdvice {

    @ExceptionHandler(CredentialUnreadableException.class)
    public ProblemDetail handle(CredentialUnreadableException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
        problem.setTitle("Credential unreadable");
        return problem;
    }

    /** A write the connection's mode cannot take is a state conflict, and says which state. */
    @ExceptionHandler(ConnectionModeConflictException.class)
    public ProblemDetail handle(ConnectionModeConflictException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
        problem.setTitle("Connection mode conflict");
        return problem;
    }
}
