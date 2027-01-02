package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The limit of an organization, and the shared-model budget of each of its workspaces. Each call must fit both, so a
 * budget of a workspace can only narrow the limit. The cap of a workspace's own provider is at {@code PUT
 * /workspaces/{workspaceSlug}/llm/budget}: the path says whose money is limited.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin")
@Tag(name = "Admin")
@RecentSignInExempt(reason = "sets a spending budget; grants no access and stores no credential")
@RequireOrganizationAdmin
@RequiredArgsConstructor
@Validated
public class OrganizationLlmBudgetController {
    private final OrganizationLlmBudgets budgets;
    private final LlmUsageAdminService usage;
    private final LlmUsageService workspaceUsage;

    public record OrganizationLlmBudgetRequestDTO(
            @NonNull
            @NotNull
            @DecimalMin("0.00")
            @Digits(integer = 8, fraction = 2)
            @Schema(description = "Limit in USD. 0 pauses paid work immediately.")
            BigDecimal monthlyBudgetUsd) {}

    @GetMapping("/llm/organization-usage")
    @Operation(
            operationId = "getOrganizationLlmUsageReport",
            summary = "Monthly AI costs and budgets of the workspaces of this organization")
    public ResponseEntity<OrganizationLlmUsageReportDTO> getUsage(
            @RequestParam(required = false)
                    @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])", message = "month must be ISO yyyy-MM")
                    @Nullable
                    String month) {
        YearMonth target = month != null ? YearMonth.parse(month) : YearMonth.now(ZoneOffset.UTC);
        return ResponseEntity.ok(usage.getOrganizationReport(target));
    }

    @GetMapping("/workspaces/{workspaceSlug}/llm/usage")
    @Operation(
            operationId = "getOrganizationWorkspaceLlmUsageReport",
            summary = "Monthly AI costs of one workspace of this organization by use and by day",
            description = "The report of the workspace itself, for an organization admin who is not a member of it.")
    public ResponseEntity<WorkspaceLlmUsageReportDTO> getWorkspaceUsage(
            @PathVariable String workspaceSlug,
            @RequestParam(required = false)
                    @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])", message = "month must be ISO yyyy-MM")
                    @Nullable
                    String month) {
        YearMonth target = month != null ? YearMonth.parse(month) : YearMonth.now(ZoneOffset.UTC);
        long workspace = workspaceUsage.teamWorkspace(workspaceSlug);
        return ResponseEntity.ok(
                OrganizationJobs.workspace(workspace).call(() -> workspaceUsage.getWorkspaceReport(workspace, target)));
    }

    @PutMapping("/workspaces/{workspaceSlug}/llm/budget")
    @Operation(
            operationId = "updateWorkspaceSharedLlmBudget",
            summary = "Choose a workspace's monthly budget for shared models: an amount, or no limit")
    @ApiResponse(responseCode = "204", description = "Budget chosen")
    @ApiResponse(
            responseCode = "422",
            description = "The body has neither an amount nor unlimited: true, or both (budget-choice-required)")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_INSTANCE_LLM_BUDGET")
    public ResponseEntity<Void> updateWorkspace(
            @PathVariable String workspaceSlug, @Valid @RequestBody UpdateLlmBudgetRequestDTO request) {
        usage.updateBudget(workspaceSlug, request);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/llm/organization-budget")
    @Operation(operationId = "getOrganizationLlmBudget", summary = "Get the monthly AI limit of this organization")
    public ResponseEntity<OrganizationLlmBudgetDTO> get() {
        return ResponseEntity.ok(budgets.get());
    }

    @PutMapping("/llm/organization-budget")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    @Operation(operationId = "updateOrganizationLlmBudget", summary = "Set the monthly AI limit of this organization")
    public ResponseEntity<OrganizationLlmBudgetDTO> update(@Valid @RequestBody OrganizationLlmBudgetRequestDTO body) {
        return ResponseEntity.ok(budgets.choose(body.monthlyBudgetUsd()));
    }

    @DeleteMapping("/llm/organization-budget")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    @Operation(
            operationId = "resetOrganizationLlmBudget",
            summary = "Remove the organization's own AI limit",
            description = "The limit of the installation and the budgets of the workspaces stay.")
    public ResponseEntity<OrganizationLlmBudgetDTO> reset() {
        return ResponseEntity.ok(budgets.choose(null));
    }
}
