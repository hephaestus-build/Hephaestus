package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.ai.models.CreateWorkspaceLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.UpdateWorkspaceLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnectionDTO;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnectionService;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmProbeResultDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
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

/**
 * Workspace-admin management of "your AI provider" — a workspace's own, tenant-scoped LLM connection.
 * Creating a connection needs the instance-wide {@code allow_workspace_connections} switch, which
 * {@link WorkspaceLlmConnectionService} checks. Existing connections stay manageable while it is off.
 *
 * <p>Create and update store the provider key and decide where the workspace's code and questions go, so they ask
 * for a recent sign-in, as the instance console does.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/llm/connections")
@Tag(
        name = "Workspace LLM",
        description = "Workspace-scoped \"bring your own\" AI provider connections, models and settings")
@RequiredArgsConstructor
@Validated
public class WorkspaceLlmConnectionController {

    private final WorkspaceLlmConnectionService connectionService;
    private final PublicApiUrls publicApiUrls;
    private final SystemSecrets secrets;
    private final LlmModelToolChoiceTests toolChoiceTests;

    @GetMapping
    @Operation(summary = "List your AI provider connections", operationId = "workspaceListLlmConnections")
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<List<WorkspaceLlmConnectionDTO>> list(WorkspaceContext workspaceContext) {
        return ResponseEntity.ok(connectionService.list(workspaceContext).stream()
                .map(connection -> WorkspaceLlmConnectionDTO.from(connection, secrets))
                .toList());
    }

    @PostMapping
    @Operation(summary = "Connect your own AI provider", operationId = "workspaceCreateLlmConnection")
    @ApiResponse(responseCode = "201", description = "Connection created; URL in the Location header")
    @ApiResponse(
            responseCode = "409",
            description = "A connection with this slug already exists in this workspace",
            content = @Content(schema = @Schema(hidden = true)))
    @RequireAtLeastWorkspaceAdmin
    @RequiresRecentSignIn(refusal = "WORKSPACE_LLM_CONNECTION_CHANGE")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_LLM_CONNECTION")
    public ResponseEntity<WorkspaceLlmConnectionDTO> create(
            WorkspaceContext workspaceContext, @Valid @RequestBody CreateWorkspaceLlmConnectionRequestDTO request) {
        WorkspaceLlmConnection created = connectionService.create(workspaceContext, request);
        URI location = publicApiUrls.uri(
                "/workspaces/{workspaceSlug}/llm/connections/{id}", workspaceContext.slug(), created.getId());
        return ResponseEntity.created(location).body(WorkspaceLlmConnectionDTO.from(created, secrets));
    }

    @RateLimited(RateLimit.MODEL_CHECK)
    @PatchMapping("/{id}")
    @Operation(summary = "Update your AI provider connection", operationId = "workspaceUpdateLlmConnection")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = WorkspaceLlmConnectionDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Connection not found",
            content = @Content(schema = @Schema(hidden = true)))
    @RequireAtLeastWorkspaceAdmin
    @RequiresRecentSignIn(refusal = "WORKSPACE_LLM_CONNECTION_CHANGE")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_LLM_CONNECTION")
    public ResponseEntity<WorkspaceLlmConnectionDTO> update(
            WorkspaceContext workspaceContext,
            @PathVariable Long id,
            @Valid @RequestBody UpdateWorkspaceLlmConnectionRequestDTO request) {
        WorkspaceLlmConnection saved = connectionService.update(workspaceContext, id, request);
        // Tested again with the new key; each model keeps its result until this test finishes.
        if (request.replacesApiKey()) toolChoiceTests.retestWorkspaceConnection(workspaceContext, id);
        return ResponseEntity.ok(WorkspaceLlmConnectionDTO.from(saved, secrets));
    }

    @RecentSignInExempt(reason = "a workspace admin can add the connection again")
    @DeleteMapping("/{id}")
    @Operation(summary = "Remove your AI provider connection", operationId = "workspaceDeleteLlmConnection")
    @ApiResponse(responseCode = "204", description = "Connection removed")
    @ApiResponse(
            responseCode = "404",
            description = "Connection not found",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "Cannot delete a connection still referenced by one or more models",
            content = @Content(schema = @Schema(hidden = true)))
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_LLM_CONNECTION")
    public ResponseEntity<Void> delete(WorkspaceContext workspaceContext, @PathVariable Long id) {
        connectionService.delete(workspaceContext, id);
        return ResponseEntity.noContent().build();
    }

    @RateLimited(RateLimit.MODEL_CHECK)
    @PostMapping("/{id}/probe")
    @Operation(summary = "Test your AI provider connection", operationId = "workspaceProbeLlmConnection")
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(
            reason = "tests a stored credential; stores only the limits the provider reports, never an admin's value")
    public ResponseEntity<WorkspaceLlmProbeResultDTO> probe(WorkspaceContext workspaceContext, @PathVariable Long id) {
        return ResponseEntity.ok(connectionService.probe(workspaceContext, id));
    }
}
