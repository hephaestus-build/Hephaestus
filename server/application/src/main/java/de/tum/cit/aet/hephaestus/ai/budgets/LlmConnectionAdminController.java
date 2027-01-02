package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.ai.models.CreateLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnection;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionProbeService;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionService;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelLimitDiscovery;
import de.tum.cit.aet.hephaestus.ai.models.LlmProbeResultDTO;
import de.tum.cit.aet.hephaestus.ai.models.ProbeLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.UpdateLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Instance-admin management of the LLM provider connection catalog: CRUD plus a "test &amp; fetch
 * models" probe.
 *
 * <p>Deliberately no class-level {@code @WorkspaceAgnostic} — a controller-wide tenancy bypass would
 * excuse every statement any handler ever reaches; the cross-tenant repository queries carry it.
 */
@RestController
@RequestMapping("/admin/llm/connections")
@Tag(name = "Admin LLM", description = "Instance-admin LLM connection and settings management")
@RequireInstanceAdmin
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
public class LlmConnectionAdminController {

    private final LlmConnectionService connectionService;
    private final PublicApiUrls publicApiUrls;
    private final LlmConnectionProbeService probeService;
    private final LlmModelLimitDiscovery limitDiscovery;
    private final SystemSecrets secrets;
    private final LlmModelToolChoiceTests toolChoiceTests;

    @GetMapping
    @Operation(summary = "List LLM connections", operationId = "adminListLlmConnections")
    public ResponseEntity<List<LlmConnectionDTO>> list() {
        return ResponseEntity.ok(connectionService.list().stream()
                .map(connection -> LlmConnectionDTO.from(connection, secrets))
                .toList());
    }

    @PostMapping
    @Operation(summary = "Create an LLM connection", operationId = "adminCreateLlmConnection")
    @ApiResponse(responseCode = "201", description = "Connection created; URL in the Location header")
    @ApiResponse(
            responseCode = "409",
            description = "An LLM connection with this slug already exists",
            content = @Content(schema = @Schema(hidden = true)))
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_CONNECTION_CREATED")
    public ResponseEntity<LlmConnectionDTO> create(@Valid @RequestBody CreateLlmConnectionRequestDTO request) {
        LlmConnection created = connectionService.create(request);
        URI location = publicApiUrls.uri("/admin/llm/connections/{id}", created.getId());
        return ResponseEntity.created(location).body(LlmConnectionDTO.from(created, secrets));
    }

    @RateLimited(RateLimit.MODEL_CHECK)
    @PatchMapping("/{id}")
    @Operation(summary = "Update an LLM connection", operationId = "adminUpdateLlmConnection")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = LlmConnectionDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "LLM connection not found",
            content = @Content(schema = @Schema(hidden = true)))
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_CONNECTION_UPDATED")
    public ResponseEntity<LlmConnectionDTO> update(
            @PathVariable Long id, @Valid @RequestBody UpdateLlmConnectionRequestDTO request) {
        LlmConnection saved = connectionService.update(id, request);
        // Tested again with the new key; each model keeps its result until this test finishes.
        if (request.replacesApiKey()) toolChoiceTests.retestInstanceConnection(id);
        return ResponseEntity.ok(LlmConnectionDTO.from(saved, secrets));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete an LLM connection", operationId = "adminDeleteLlmConnection")
    @ApiResponse(responseCode = "204", description = "Connection deleted")
    @ApiResponse(
            responseCode = "404",
            description = "LLM connection not found",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "Cannot delete a connection still referenced by one or more models",
            content = @Content(schema = @Schema(hidden = true)))
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_CONNECTION_DELETED")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        connectionService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @RecentSignInExempt(reason = "tests a stored credential; stores no configuration")
    @RateLimited(RateLimit.MODEL_CHECK)
    @PostMapping("/{id}/probe")
    @Operation(summary = "Test a stored connection and fetch its models", operationId = "adminProbeLlmConnection")
    @AuditExempt(
            reason = "tests a stored credential; stores only the limits the provider reports, never an admin's value")
    public ResponseEntity<LlmProbeResultDTO> probe(@PathVariable Long id) {
        return ResponseEntity.ok(limitDiscovery.probeInstanceConnection(id));
    }

    @RecentSignInExempt(reason = "tests a draft credential the caller already holds; stores no configuration")
    @RateLimited(RateLimit.MODEL_CHECK)
    @PostMapping("/probe")
    @Operation(summary = "Test a draft connection and fetch its models", operationId = "adminProbeLlmConnectionDraft")
    @AuditExempt(reason = "tests a draft connection before it is saved; stores no configuration")
    public ResponseEntity<LlmProbeResultDTO> probeDraft(@Valid @RequestBody ProbeLlmConnectionRequestDTO request) {
        return ResponseEntity.ok(probeService.probeDraft(request));
    }
}
