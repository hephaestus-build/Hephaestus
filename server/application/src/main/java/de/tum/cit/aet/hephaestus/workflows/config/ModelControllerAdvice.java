package de.tum.cit.aet.hephaestus.workflows.config;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.workflows.catalog.InstanceLlmSettingsController;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmCallPoolAdminController;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmConnectionAdminController;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmConnectionInUseException;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmConnectionSlugConflictException;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelAdminController;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelInUseException;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelSlugConflictException;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelUpstreamIdConflictException;
import de.tum.cit.aet.hephaestus.workflows.catalog.WorkspaceLlmConnectionController;
import de.tum.cit.aet.hephaestus.workflows.catalog.WorkspaceLlmModelController;
import de.tum.cit.aet.hephaestus.workflows.catalog.WorkspaceLlmSettingsController;
import de.tum.cit.aet.hephaestus.workflows.gateway.AgentProblems;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmUsageAdminController;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmUsageController;
import de.tum.cit.aet.hephaestus.workflows.usage.WorkspaceLlmBudgetController;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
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
            WorkspaceLlmBudgetController.class,
        })
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ModelControllerAdvice {

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail handleOptimisticLockingFailure() {
        return AgentProblems.concurrentModification();
    }

    /** {@code declaredTier} lets the client name the tier from its own label registry. */
    @ExceptionHandler(ModelAssignmentSlotMismatchException.class)
    ProblemDetail handleBindingSlotMismatch(ModelAssignmentSlotMismatchException exception) {
        ProblemDetail problem = AgentProblems.conflict(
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
        return AgentProblems.conflict(
                ProblemType.LLM_CONNECTION_IN_USE, "LLM connection is in use", exception.getMessage());
    }

    @ExceptionHandler(LlmModelInUseException.class)
    ProblemDetail handleModelInUse(LlmModelInUseException exception) {
        return AgentProblems.conflict(ProblemType.LLM_MODEL_IN_USE, "LLM model is in use", exception.getMessage());
    }

    @ExceptionHandler(LlmConnectionSlugConflictException.class)
    ProblemDetail handleConnectionSlugConflict(LlmConnectionSlugConflictException exception) {
        return AgentProblems.conflict(
                ProblemType.LLM_CONNECTION_SLUG_CONFLICT, "LLM connection slug conflict", exception.getMessage());
    }

    @ExceptionHandler(LlmModelSlugConflictException.class)
    ProblemDetail handleModelSlugConflict(LlmModelSlugConflictException exception) {
        return AgentProblems.conflict(
                ProblemType.LLM_MODEL_SLUG_CONFLICT, "LLM model slug conflict", exception.getMessage());
    }

    @ExceptionHandler(LlmModelUpstreamIdConflictException.class)
    ProblemDetail handleModelUpstreamIdConflict(LlmModelUpstreamIdConflictException exception) {
        return AgentProblems.conflict(
                ProblemType.LLM_MODEL_UPSTREAM_ID_CONFLICT, "LLM model upstream id conflict", exception.getMessage());
    }
}
