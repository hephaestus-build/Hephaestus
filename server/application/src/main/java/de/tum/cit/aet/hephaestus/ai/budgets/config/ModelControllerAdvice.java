package de.tum.cit.aet.hephaestus.ai.budgets.config;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmConnectionAdminController;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmModelAdminController;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageAdminController;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageController;
import de.tum.cit.aet.hephaestus.ai.budgets.OrganizationLlmBudgetController;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceLlmBudgetController;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceLlmConnectionController;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceLlmModelController;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsController;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolAdminController;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionInUseException;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionSlugConflictException;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelInUseException;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelSlugConflictException;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelUpstreamIdConflictException;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmSettingsController;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelAssignmentController;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelAssignmentSlotMismatchException;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalAiSettingsController;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelUnusableException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The conflicts of the model catalog, the model assignments and the AI budgets. */
// Explicit handlers run before GlobalControllerAdvice, which precedes ResponseStatusExceptionResolver.
@RestControllerAdvice(
        assignableTypes = {
            InstanceLlmSettingsController.class,
            LlmCallPoolAdminController.class,
            LlmConnectionAdminController.class,
            LlmModelAdminController.class,
            WorkspaceLlmConnectionController.class,
            WorkspaceLlmModelController.class,
            WorkspaceLlmSettingsController.class,
            ModelAssignmentController.class,
            PersonalAiController.class,
            PersonalAiSettingsController.class,
            LlmUsageAdminController.class,
            LlmUsageController.class,
            OrganizationLlmBudgetController.class,
            WorkspaceLlmBudgetController.class,
        })
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ModelControllerAdvice {

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail handleOptimisticLockingFailure() {
        // Clients distinguish this conflict from the generic 409 that GlobalControllerAdvice returns.
        return conflict(
                ProblemType.CONCURRENT_MODIFICATION,
                "Concurrent modification",
                "The record changed while the server processed this request. Try again.");
    }

    /** {@code declaredTier} lets the client name the tier from its own label registry. */
    @ExceptionHandler(ModelAssignmentSlotMismatchException.class)
    ProblemDetail handleBindingSlotMismatch(ModelAssignmentSlotMismatchException exception) {
        ProblemDetail problem = conflict(
                ProblemType.MODEL_ASSIGNMENT_SLOT_MISMATCH, "Model does not fill this row", exception.getMessage());
        DataHandlingTier declaredTier = exception.declaredTier();
        if (declaredTier != null) {
            problem.setProperty("declaredTier", declaredTier);
        }
        return problem;
    }

    @ExceptionHandler(PersonalModelUnusableException.class)
    ProblemDetail handlePersonalModelUnusable(PersonalModelUnusableException exception) {
        ProblemDetail problem = ProblemType.PERSONAL_MODEL_UNUSABLE.problem(
                HttpStatus.CONFLICT, "Model cannot answer personal conversations", exception.getMessage());
        if (exception.reason() != null) problem.setProperty("reason", exception.reason());
        if (exception.declaredTier() != null) problem.setProperty("declaredTier", exception.declaredTier());
        return problem;
    }

    @ExceptionHandler(LlmConnectionInUseException.class)
    ProblemDetail handleConnectionInUse(LlmConnectionInUseException exception) {
        return conflict(ProblemType.LLM_CONNECTION_IN_USE, "LLM connection is in use", exception.getMessage());
    }

    @ExceptionHandler(LlmModelInUseException.class)
    ProblemDetail handleModelInUse(LlmModelInUseException exception) {
        return conflict(ProblemType.LLM_MODEL_IN_USE, "LLM model is in use", exception.getMessage());
    }

    @ExceptionHandler(LlmConnectionSlugConflictException.class)
    ProblemDetail handleConnectionSlugConflict(LlmConnectionSlugConflictException exception) {
        return conflict(
                ProblemType.LLM_CONNECTION_SLUG_CONFLICT, "LLM connection slug conflict", exception.getMessage());
    }

    @ExceptionHandler(LlmModelSlugConflictException.class)
    ProblemDetail handleModelSlugConflict(LlmModelSlugConflictException exception) {
        return conflict(ProblemType.LLM_MODEL_SLUG_CONFLICT, "LLM model slug conflict", exception.getMessage());
    }

    @ExceptionHandler(LlmModelUpstreamIdConflictException.class)
    ProblemDetail handleModelUpstreamIdConflict(LlmModelUpstreamIdConflictException exception) {
        return conflict(
                ProblemType.LLM_MODEL_UPSTREAM_ID_CONFLICT, "LLM model upstream id conflict", exception.getMessage());
    }

    /** A {@code 409} with the message of the owner's own domain exception, which is written for the reader. */
    private static ProblemDetail conflict(ProblemType type, String title, @Nullable String message) {
        return type.problem(
                HttpStatus.CONFLICT,
                title,
                Optional.ofNullable(message)
                        .map(LoggingUtils::sanitizeForLog)
                        .filter(s -> !s.isBlank())
                        .orElse("The server could not process this request."));
    }
}
