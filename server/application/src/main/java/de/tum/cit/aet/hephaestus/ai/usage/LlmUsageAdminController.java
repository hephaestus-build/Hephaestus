package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.ai.budgets.NewWorkspaceBudgetDTO;
import de.tum.cit.aet.hephaestus.ai.budgets.NewWorkspaceBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.UpdateLlmBudgetRequestDTO;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the instance admin decides about AI cost: the limit of the installation, and the budget that a new workspace
 * starts with. {@link OrganizationLlmBudgetController} serves the budgets of an organization and its workspaces.
 */
@RestController
@RequestMapping("/admin")
@Tag(name = "Admin")
@RecentSignInExempt(reason = "sets a spending budget; grants no access and stores no credential")
@RequireInstanceAdmin
@ConditionalOnServerRole
@Validated
public class LlmUsageAdminController {

    private final LlmUsageAdminService llmUsageAdminService;
    private final NewWorkspaceBudgetService newWorkspaceBudgetService;

    public LlmUsageAdminController(
            LlmUsageAdminService llmUsageAdminService, NewWorkspaceBudgetService newWorkspaceBudgetService) {
        this.llmUsageAdminService = llmUsageAdminService;
        this.newWorkspaceBudgetService = newWorkspaceBudgetService;
    }

    @GetMapping("/llm/usage")
    @Operation(summary = "Monthly costs of shared models by organization", operationId = "adminGetLlmUsageReport")
    public ResponseEntity<AdminLlmUsageReportDTO> getReport(
            @RequestParam(required = false)
                    @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])", message = "month must be ISO yyyy-MM")
                    @Nullable
                    String month) {
        YearMonth target = month != null ? YearMonth.parse(month) : YearMonth.now(ZoneOffset.UTC);
        return ResponseEntity.ok(llmUsageAdminService.getReport(target));
    }

    @PutMapping("/llm/installation-budget")
    @Operation(
            summary = "Set the monthly limit for models the installation provides",
            operationId = "adminUpdateInstallationLlmBudget")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    public ResponseEntity<Void> chooseInstallation(@Valid @RequestBody UpdateLlmBudgetRequestDTO request) {
        llmUsageAdminService.chooseInstallation(request);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/llm/installation-budget")
    @Operation(
            summary = "Clear the installation limit and keep spending records",
            operationId = "adminClearInstallationLlmBudget")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    public ResponseEntity<Void> clearInstallation() {
        llmUsageAdminService.clearInstallation();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/llm/new-workspace-budget")
    @Operation(
            summary = "Get the shared-model budget that a new workspace starts with",
            operationId = "adminGetNewWorkspaceLlmBudget")
    public ResponseEntity<NewWorkspaceBudgetDTO> getNewWorkspaceBudget() {
        return ResponseEntity.ok(newWorkspaceBudgetService.get());
    }

    @PutMapping("/llm/new-workspace-budget")
    @Operation(
            summary = "Choose the shared-model budget that a new workspace starts with: an amount, or no limit",
            description = "Applies only to workspaces created afterwards. The body is the one of a workspace's budget.",
            operationId = "adminUpdateNewWorkspaceLlmBudget")
    @ApiResponse(responseCode = "200", description = "The default after the change")
    @ApiResponse(
            responseCode = "422",
            description = "The body has neither an amount nor unlimited: true, or both (budget-choice-required)",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    public ResponseEntity<NewWorkspaceBudgetDTO> updateNewWorkspaceBudget(
            @Valid @RequestBody UpdateLlmBudgetRequestDTO request) {
        return ResponseEntity.ok(newWorkspaceBudgetService.choose(request.chosenAmountUsd()));
    }

    @DeleteMapping("/llm/new-workspace-budget")
    @Operation(
            summary = "Clear the shared-model budget that a new workspace starts with",
            description = "A workspace created afterwards has no choice for that budget until an organization admin"
                    + " makes one. Existing workspaces keep their own budget.",
            operationId = "adminClearNewWorkspaceLlmBudget")
    @ApiResponse(responseCode = "200", description = "The default after the change")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    public ResponseEntity<NewWorkspaceBudgetDTO> clearNewWorkspaceBudget() {
        return ResponseEntity.ok(newWorkspaceBudgetService.clear());
    }
}
