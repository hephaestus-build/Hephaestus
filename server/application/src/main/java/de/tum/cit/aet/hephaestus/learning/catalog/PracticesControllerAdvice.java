package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.learning.material.StaleDraftException;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeChangeRefusedException;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeGroupSlugConflictException;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeSlugConflictException;
import de.tum.cit.aet.hephaestus.learning.practice.StalePracticesException;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.learning.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.learning.version.PracticeTooLargeException;
import de.tum.cit.aet.hephaestus.learning.version.StalePracticeVersionException;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowFileProblem;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

// Practices exception handling stays in this module to avoid a dependency cycle with core.
@RestControllerAdvice(basePackages = "de.tum.cit.aet.hephaestus.learning")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PracticesControllerAdvice {

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail handleUnreadableRequest(HttpMessageNotReadableException exception) {
        if (exception.getMostSpecificCause() instanceof ClosedPracticeInput.UnknownField unknown)
            return problem(HttpStatus.BAD_REQUEST, "Invalid request", unknown.getMessage());
        return problem(HttpStatus.BAD_REQUEST, "Bad Request", "Failed to read request");
    }

    @ExceptionHandler(StaleDraftException.class)
    ProblemDetail handleStaleDraft(StaleDraftException exception) {
        var detail =
                ProblemType.CHANGED_SINCE_SHOWN.problem(HttpStatus.CONFLICT, "Draft changed", exception.getMessage());
        detail.setProperty("reason", exception.reason());
        detail.setProperty("updatedBy", exception.updatedBy());
        detail.setProperty("updatedAt", exception.updatedAt());
        return detail;
    }

    @ExceptionHandler(StalePracticeVersionException.class)
    ProblemDetail handleStaleVersion(StalePracticeVersionException exception) {
        var detail = problem(
                HttpStatus.CONFLICT,
                "Practice version changed",
                Objects.toString(exception.getMessage(), "The practice version changed."));
        detail.setType(ProblemType.PRACTICE_VERSION_CHANGED.uri());
        detail.setProperty("currentVersionId", exception.currentVersionId());
        return detail;
    }

    @ExceptionHandler(StalePracticesException.class)
    ProblemDetail handleStalePractices(StalePracticesException exception) {
        var detail = ProblemType.PRACTICE_VERSION_CHANGED.problem(
                HttpStatus.CONFLICT, "Practice version changed", exception.getMessage());
        detail.setProperty("conflicts", exception.conflicts());
        if (exception.conflicts().size() == 1)
            detail.setProperty(
                    "currentVersionId", exception.conflicts().getFirst().currentVersionId());
        return detail;
    }

    /** A field that the admin left out is a 400 with its name; a choice that this version does not permit is a 422. */
    @ExceptionHandler(PracticeChangeRefusedException.class)
    ProblemDetail handleRefusedChange(PracticeChangeRefusedException exception) {
        var field = switch (exception.reason()) {
            case EXPECTED_VERSION_MISSING -> "expectedVersionId";
            case EXPECTATION_MISSING -> "expectation";
            case REASON_MISSING, REASON_INVALID -> "reason";
            case NOTHING_CHANGED,
                    NOT_TESTED,
                    NOT_PUBLISHED,
                    NOT_THE_NEWEST_DRAFT,
                    MIXED_NOT_CONFIRMED,
                    INCOMPATIBLE_WORKFLOW,
                    CHECK_IN_USE,
                    CANNOT_RUN -> null;
        };
        var code = exception.reason().name().toLowerCase(Locale.ROOT).replace('_', '-');
        var detail = ProblemType.PRACTICE_CHANGE_REFUSED.labelledProblem(
                field == null ? HttpStatus.UNPROCESSABLE_CONTENT : HttpStatus.BAD_REQUEST,
                "Practice change refused",
                new LabelDTO("practice-change.refused." + code, null, exception.getMessage()));
        detail.setProperty("practiceSlug", exception.practiceSlug());
        if (field != null) detail.setProperty("errors", Map.of(field, List.of(exception.getMessage())));
        return detail;
    }

    @ExceptionHandler(PracticeTooLargeException.class)
    ProblemDetail handleTooLarge(PracticeTooLargeException exception) {
        var detail = ProblemType.PRACTICE_TOO_LARGE.problem(
                HttpStatus.CONTENT_TOO_LARGE, "Practice too large", exception.getMessage());
        detail.setProperty("sizeBytes", exception.sizeBytes());
        detail.setProperty("limitBytes", (long) PracticeFiles.MAX_BYTES);
        detail.setProperty("largestFiles", exception.largestFiles());
        return detail;
    }

    @ExceptionHandler(WorkflowFileProblem.class)
    ProblemDetail handleWorkflowFile(WorkflowFileProblem exception) {
        var detail = problem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Workflow file refused",
                Objects.toString(exception.getMessage(), "The workflow file is not valid."));
        detail.setProperty("problems", List.of(PracticeFiles.workflowProblem(exception)));
        return detail;
    }

    @ExceptionHandler(PracticeSlugConflictException.class)
    ProblemDetail handleSlugConflict(PracticeSlugConflictException exception) {
        var detail = problem(
                HttpStatus.CONFLICT,
                "Practice slug conflict",
                Objects.toString(exception.getMessage(), "Request failed"));
        detail.setType(ProblemType.PRACTICE_SLUG_CONFLICT.uri());
        return detail;
    }

    @ExceptionHandler(PracticeGroupSlugConflictException.class)
    ProblemDetail handleGroupSlugConflict(PracticeGroupSlugConflictException exception) {
        return problem(
                HttpStatus.CONFLICT,
                "Practice group slug conflict",
                Objects.toString(exception.getMessage(), "Request failed"));
    }

    @ExceptionHandler(CatalogConflictException.class)
    ProblemDetail handleCatalogConflict(CatalogConflictException exception) {
        return problem(
                HttpStatus.CONFLICT,
                "Practice catalog conflict",
                Objects.toString(exception.getMessage(), "Request failed"));
    }

    private ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setTitle(title);
        problem.setDetail(Optional.ofNullable(detail)
                .map(LoggingUtils::sanitizeForLog)
                .filter(s -> !s.isBlank())
                .orElse("The practice request could not be processed."));
        return problem;
    }
}
