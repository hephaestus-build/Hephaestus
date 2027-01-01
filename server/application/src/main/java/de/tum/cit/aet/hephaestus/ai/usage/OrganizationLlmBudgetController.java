package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A workspace keeps its own budgets. Each call must fit both, so a workspace can only narrow this limit. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/llm/organization-budget")
@Tag(name = "Admin")
@RecentSignInExempt(reason = "sets a spending budget; grants no access and stores no credential")
@RequireOrganizationAdmin
@RequiredArgsConstructor
public class OrganizationLlmBudgetController {
    private final OrganizationLlmBudgets budgets;

    public record OrganizationLlmBudgetRequestDTO(
            @NonNull
            @NotNull
            @DecimalMin("0.00")
            @Digits(integer = 8, fraction = 2)
            @Schema(description = "Limit in USD. 0 pauses paid work immediately.")
            BigDecimal monthlyBudgetUsd) {}

    @GetMapping
    @Operation(operationId = "getOrganizationLlmBudget", summary = "Get the monthly AI limit of this organization")
    public ResponseEntity<OrganizationLlmBudgetDTO> get() {
        return ResponseEntity.ok(budgets.get());
    }

    @PutMapping
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    @Operation(operationId = "updateOrganizationLlmBudget", summary = "Set the monthly AI limit of this organization")
    public ResponseEntity<OrganizationLlmBudgetDTO> update(@Valid @RequestBody OrganizationLlmBudgetRequestDTO body) {
        return ResponseEntity.ok(budgets.choose(body.monthlyBudgetUsd()));
    }

    @DeleteMapping
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_SETTINGS_CHANGED")
    @Operation(
            operationId = "resetOrganizationLlmBudget",
            summary = "Remove the organization's own AI limit",
            description = "The limit of the installation and the budgets of the workspaces stay.")
    public ResponseEntity<OrganizationLlmBudgetDTO> reset() {
        return ResponseEntity.ok(budgets.choose(null));
    }
}
