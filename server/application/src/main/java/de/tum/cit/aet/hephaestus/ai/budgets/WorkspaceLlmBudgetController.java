package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * The workspace's own monthly cap on spend through its own connected provider. The host-funded purse
 * has its own cap at {@code PUT /admin/workspaces/{workspaceSlug}/llm/budget}, which this cannot touch.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/llm/budget")
@Tag(name = "LLM Usage", description = "Per-workspace LLM spend rollup and budget status")
@Validated
public class WorkspaceLlmBudgetController {

    private final LlmUsageService llmUsageService;

    public WorkspaceLlmBudgetController(LlmUsageService llmUsageService) {
        this.llmUsageService = llmUsageService;
    }

    @PutMapping
    @Operation(
            summary = "Choose this workspace's monthly budget on its own-provider LLM spend: an amount, or no limit",
            operationId = "updateWorkspaceLlmBudget")
    @ApiResponse(responseCode = "204", description = "Budget chosen")
    @ApiResponse(
            responseCode = "422",
            description = "The body has neither an amount nor unlimited: true, or both (budget-choice-required)")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_OWN_PROVIDER_LLM_BUDGET")
    public ResponseEntity<Void> updateBudget(
            WorkspaceContext workspaceContext, @Valid @RequestBody UpdateLlmBudgetRequestDTO request) {
        llmUsageService.updateOwnProviderBudget(workspaceContext.id(), request.chosenAmountUsd());
        return ResponseEntity.noContent().build();
    }
}
