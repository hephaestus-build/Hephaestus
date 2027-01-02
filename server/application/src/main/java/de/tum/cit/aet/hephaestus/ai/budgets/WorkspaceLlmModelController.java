package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.ai.models.AvailableLlmModelDTO;
import de.tum.cit.aet.hephaestus.ai.models.CreateWorkspaceLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolService;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelCapabilitiesDTO;
import de.tum.cit.aet.hephaestus.ai.models.ToolChoiceTestError;
import de.tum.cit.aet.hephaestus.ai.models.UpdateWorkspaceLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelDTO;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Workspace-admin management of models on "your AI provider", plus the available-models projection a
 * workspace admin binds a Task's model from.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/llm")
@Tag(
        name = "Workspace LLM",
        description = "Workspace-scoped \"bring your own\" AI provider connections, models and settings")
@RequiredArgsConstructor
@Validated
public class WorkspaceLlmModelController {

    private final WorkspaceLlmModelService modelService;
    private final PublicApiUrls publicApiUrls;
    private final LlmCallPoolService callPools;
    private final LlmModelToolChoiceTests toolChoiceTests;

    @RateLimited(RateLimit.MODEL_CHECK)
    @PostMapping("/connections/{connectionId}/models")
    @Operation(summary = "Create a model on your AI provider", operationId = "workspaceCreateLlmModel")
    @ApiResponse(responseCode = "201", description = "Model created; URL in the Location header")
    @ApiResponse(
            responseCode = "404",
            description = "AI provider connection not found",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "A model with this slug or upstream model id already exists on the connection",
            content = @Content(schema = @Schema(hidden = true)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_LLM_MODEL")
    public ResponseEntity<WorkspaceLlmModelDTO> create(
            WorkspaceContext workspaceContext,
            @PathVariable Long connectionId,
            @Valid @RequestBody CreateWorkspaceLlmModelRequestDTO request) {
        WorkspaceLlmModel created = modelService.create(workspaceContext, connectionId, request);
        // The create has committed, so a test that does not finish leaves the model saved and untested.
        ToolChoiceTestError testError = toolChoiceTests.testWorkspaceAfterSave(workspaceContext, created.getId());
        URI location = publicApiUrls.uri(
                "/workspaces/{workspaceSlug}/llm/models/{id}", workspaceContext.slug(), created.getId());
        return ResponseEntity.created(location)
                .body(toDTO(modelService.get(workspaceContext, created.getId()), testError));
    }

    @GetMapping("/models")
    @Operation(summary = "List models on your AI provider", operationId = "workspaceListLlmModels")
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<List<WorkspaceLlmModelDTO>> list(WorkspaceContext workspaceContext) {
        return ResponseEntity.ok(modelService.list(workspaceContext).stream()
                .map(model -> toDTO(model, null))
                .toList());
    }

    @RateLimited(RateLimit.MODEL_CHECK)
    @PatchMapping("/models/{id}")
    @Operation(summary = "Update a model on your AI provider", operationId = "workspaceUpdateLlmModel")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WorkspaceLlmModelDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Model not found",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "Another model on the connection already uses this upstream model id",
            content = @Content(schema = @Schema(hidden = true)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_LLM_MODEL")
    public ResponseEntity<WorkspaceLlmModelDTO> update(
            WorkspaceContext workspaceContext,
            @PathVariable Long id,
            @Valid @RequestBody UpdateWorkspaceLlmModelRequestDTO request) {
        boolean enabling = Boolean.TRUE.equals(request.enabled())
                && !modelService.get(workspaceContext, id).isEnabled();
        WorkspaceLlmModel saved = modelService.update(workspaceContext, id, request);
        if (!enabling || saved.getForcedToolChoice() != null) return ResponseEntity.ok(toDTO(saved, null));
        // An untested model that goes live is tested once, after its save has committed.
        ToolChoiceTestError testError = toolChoiceTests.testWorkspaceAfterSave(workspaceContext, id);
        return ResponseEntity.ok(toDTO(modelService.get(workspaceContext, id), testError));
    }

    @RateLimited(RateLimit.MODEL_CHECK)
    @PutMapping("/models/{id}/capabilities")
    @Operation(
            summary = "Probe the model's forced tool-choice capability",
            operationId = "workspaceProbeLlmModelCapabilities")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_LLM_MODEL")
    public ResponseEntity<LlmModelCapabilitiesDTO> probeCapabilities(
            WorkspaceContext workspaceContext, @PathVariable Long id) {
        return ResponseEntity.ok(toolChoiceTests.testWorkspace(workspaceContext, id));
    }

    @RecentSignInExempt(reason = "a workspace admin can add the model again")
    @DeleteMapping("/models/{id}")
    @Operation(summary = "Remove a model on your AI provider", operationId = "workspaceDeleteLlmModel")
    @ApiResponse(responseCode = "204", description = "Model removed")
    @ApiResponse(
            responseCode = "404",
            description = "Model not found",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "Cannot delete a model still assigned to a purpose",
            content = @Content(schema = @Schema(hidden = true)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_LLM_MODEL")
    public ResponseEntity<Void> delete(WorkspaceContext workspaceContext, @PathVariable Long id) {
        modelService.delete(workspaceContext, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/available-models")
    @Operation(
            summary = "List models this workspace can bind a Task to (shared + your own)",
            operationId = "workspaceListAvailableLlmModels")
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<List<AvailableLlmModelDTO>> availableModels(WorkspaceContext workspaceContext) {
        return ResponseEntity.ok(modelService.availableModels(workspaceContext));
    }

    private WorkspaceLlmModelDTO toDTO(WorkspaceLlmModel model, @Nullable ToolChoiceTestError toolChoiceTestError) {
        return WorkspaceLlmModelDTO.from(
                model, callPools.find(model.getCallPoolId()).orElse(null), toolChoiceTestError);
    }
}
