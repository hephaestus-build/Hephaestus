package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.InsufficientWorkspacePermissionsException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.InvalidWorkspaceSlugException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.LastOwnerRemovalException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.OwnerRoleFollowsNoProviderException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceHasOwnerException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceLifecycleViolationException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.WorkspaceSlugConflictException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspacePurgeBlockedException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceResumeBlockedException;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * One step after the advices of the highest order: it answers every controller and names wide types, such as
 * {@link ResponseStatusException}, that one of those advices may answer in its own way.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class WorkspaceControllerAdvice {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceControllerAdvice.class);

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ProblemDetail> handleResponseStatus(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .headers(exception.getHeaders())
                .body(exception.getBody());
    }

    @ExceptionHandler(EntityNotFoundException.class)
    ProblemDetail handleNotFound(EntityNotFoundException exception) {
        return problem(
                HttpStatus.NOT_FOUND,
                "Resource not found",
                Objects.requireNonNullElse(exception.getMessage(), "Unexpected error"));
    }

    @ExceptionHandler(InvalidWorkspaceSlugException.class)
    ProblemDetail handleBadRequest(InvalidWorkspaceSlugException exception) {
        return problem(
                HttpStatus.BAD_REQUEST,
                "Invalid workspace request",
                userFacingDetail(Objects.requireNonNullElse(exception.getMessage(), "Unexpected error")));
    }

    @ExceptionHandler(WorkspaceSlugConflictException.class)
    ProblemDetail handleConflict(WorkspaceSlugConflictException exception) {
        return problem(
                HttpStatus.CONFLICT,
                "Workspace slug conflict",
                userFacingDetail(Objects.requireNonNullElse(exception.getMessage(), "Unexpected error")));
    }

    @ExceptionHandler(InsufficientWorkspacePermissionsException.class)
    ProblemDetail handleInsufficientPermissions(InsufficientWorkspacePermissionsException exception) {
        return problem(
                HttpStatus.FORBIDDEN,
                "Insufficient workspace permissions",
                Objects.requireNonNullElse(exception.getMessage(), "Access denied"));
    }

    @ExceptionHandler(OwnerRoleFollowsNoProviderException.class)
    ProblemDetail handleOwnerRoleFollowsNoProvider(OwnerRoleFollowsNoProviderException exception) {
        return problem(
                HttpStatus.CONFLICT,
                "Owner role set by a person",
                Objects.requireNonNullElse(exception.getMessage(), "An owner's role is always set by a person"));
    }

    @ExceptionHandler(LastOwnerRemovalException.class)
    ProblemDetail handleLastOwnerRemoval(LastOwnerRemovalException exception) {
        return ProblemType.WORKSPACE_OWNER_REQUIRED.problem(
                HttpStatus.CONFLICT,
                "Workspace owner required",
                userFacingDetail(Objects.requireNonNullElse(exception.getMessage(), "The workspace needs an owner.")));
    }

    @ExceptionHandler(WorkspaceHasOwnerException.class)
    ProblemDetail handleWorkspaceHasOwner(WorkspaceHasOwnerException exception) {
        return problem(
                HttpStatus.CONFLICT,
                "Workspace has an owner",
                userFacingDetail(Objects.requireNonNullElse(exception.getMessage(), "The workspace has an owner.")));
    }

    @ExceptionHandler(WorkspaceLifecycleViolationException.class)
    ProblemDetail handleLifecycleViolation(WorkspaceLifecycleViolationException exception) {
        return lifecycleConflict(exception.getMessage());
    }

    @ExceptionHandler(WorkspacePurgeBlockedException.class)
    ProblemDetail handlePurgeBlocked(WorkspacePurgeBlockedException exception) {
        return lifecycleConflict(exception.getMessage());
    }

    @ExceptionHandler(WorkspaceResumeBlockedException.class)
    ProblemDetail handleResumeBlocked(WorkspaceResumeBlockedException exception) {
        return lifecycleConflict(exception.getMessage());
    }

    private ProblemDetail lifecycleConflict(@Nullable String message) {
        return problem(
                HttpStatus.CONFLICT,
                "Workspace lifecycle violation",
                userFacingDetail(Objects.requireNonNullElse(message, "Unexpected error")));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail handleMethodArgumentNotValid(MethodArgumentNotValidException exception) {
        Map<String, List<String>> errors = exception.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.groupingBy(
                        FieldError::getField, Collectors.mapping(FieldError::getDefaultMessage, Collectors.toList())));

        return problemWithErrors(
                HttpStatus.BAD_REQUEST,
                "Validation failed",
                "Some fields need changes. Check your entries and try again.",
                errors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail handleConstraintViolation(ConstraintViolationException exception) {
        Map<String, List<String>> errors = exception.getConstraintViolations().stream()
                .collect(Collectors.groupingBy(
                        violation -> leafProperty(violation).orElse("value"),
                        Collectors.mapping(ConstraintViolation::getMessage, Collectors.toList())));

        return problemWithErrors(
                HttpStatus.BAD_REQUEST,
                "Validation failed",
                "Some values need changes. Check your entries and try again.",
                errors);
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail handleIllegalState(IllegalStateException exception) {
        log.error("Encountered unexpected workspace state", exception);
        return problem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Workspace operation failed",
                "We could not complete the workspace request. Try again in a moment.");
    }

    private ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setTitle(title);
        problem.setDetail(userFacingDetail(detail));
        return problem;
    }

    private ProblemDetail problemWithErrors(
            HttpStatus status, String title, String detail, Map<String, List<String>> errors) {
        ProblemDetail problem = problem(status, title, detail);
        problem.setProperty("errors", errors);
        return problem;
    }

    private String userFacingDetail(String detail) {
        return Optional.ofNullable(detail)
                .map(LoggingUtils::sanitizeForLog)
                .filter(s -> !s.isBlank())
                .orElse("The workspace request could not be processed.");
    }

    private Optional<String> leafProperty(ConstraintViolation<?> violation) {
        Path path = violation.getPropertyPath();
        String leaf = null;
        for (Path.Node node : path) {
            leaf = node.getName();
        }
        return Optional.ofNullable(leaf);
    }
}
