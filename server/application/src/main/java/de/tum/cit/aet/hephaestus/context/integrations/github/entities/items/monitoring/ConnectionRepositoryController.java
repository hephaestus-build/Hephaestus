package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The repositories that one GitHub connection reads. An admin sees the name and the ID of a repository here, and never
 * how much work is in it.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/repositories")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
@Tag(name = "GitHub repositories", description = "The repositories that a GitHub connection reads")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The workspace has no GitHub connection with this ID, or it does not include this repository",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionRepositoryController {
    private static final String INGESTION =
            "which repositories are read is ingestion scope, not a control that gates delivery; not recorded";

    private final ConnectionRepositoryService repositories;

    @GetMapping
    @Operation(operationId = "listConnectionRepositories", summary = "List the repositories of a GitHub connection")
    @ApiResponse(
            responseCode = "200",
            description = "Each included repository, also one that GitHub does not show anymore")
    public ConnectionRepositoryListDTO listConnectionRepositories(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        return repositories.list(
                workspace.id(),
                connectionId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/available")
    @Operation(
            operationId = "listAvailableConnectionRepositories",
            summary =
                    "Ask GitHub for the repository with this full name, if the connection can read it and does not include it")
    @ApiResponse(responseCode = "200", description = "The repository, or none. The answer is not cached")
    @ApiResponse(
            responseCode = "400",
            description = "The full name is absent or too long",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active, or its repositories are chosen in GitHub",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<AvailableRepositoriesDTO> listAvailableConnectionRepositories(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @RequestParam @NotBlank @Size(max = 200) String q) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(repositories.available(workspace.id(), connectionId, q));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @Operation(
            operationId = "includeConnectionRepositories",
            summary = "Include repositories in what a GitHub connection reads")
    @ApiResponse(responseCode = "200", description = "Each repository of the request, included or refused")
    @ApiResponse(
            responseCode = "400",
            description = "The request names no repository, too many, or one without an ID or a name",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active, or its repositories are chosen in GitHub",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = INGESTION)
    public IncludedRepositoriesDTO includeConnectionRepositories(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody IncludeRepositoriesRequestDTO request) {
        return repositories.include(
                workspace,
                connectionId,
                request.repositories(),
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{nativeId}")
    @Operation(
            operationId = "getConnectionRepository",
            summary = "Read one repository of a GitHub connection, and what its end removes")
    @ApiResponse(responseCode = "200", description = "The repository")
    public ConnectionRepositoryDetailDTO getConnectionRepository(
            WorkspaceContext workspace, @PathVariable long connectionId, @PathVariable String nativeId) {
        return repositories.one(
                workspace.id(),
                connectionId,
                nativeId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @PatchMapping("/{nativeId}")
    @Operation(
            operationId = "updateConnectionRepository",
            summary = "Choose this connection to review and write in a repository that several connections read",
            description = "A review that started keeps its connection.")
    @ApiResponse(responseCode = "200", description = "The repository after the change")
    @ApiResponse(
            responseCode = "400",
            description = "The request does not say that the connection acts",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active, or it does not reach the repository now",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REPOSITORY_CONNECTION")
    public ConnectionRepositoryDTO updateConnectionRepository(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable String nativeId,
            @Valid @RequestBody UpdateConnectionRepositoryRequestDTO request) {
        return repositories.act(
                workspace.id(),
                connectionId,
                nativeId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @RecentSignInExempt(reason = "a workspace admin can include the repository again, and the next sync restores it")
    @DeleteMapping("/{nativeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "endConnectionRepository",
            summary = "End a repository and remove its work from Hephaestus")
    @ApiResponse(responseCode = "204", description = "The connection does not include the repository anymore")
    @ApiResponse(
            responseCode = "400",
            description = "The version is absent",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The connection is not active, its repositories are chosen in GitHub, or the repository was included again since",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = INGESTION)
    public void endConnectionRepository(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable String nativeId,
            @RequestParam @NotBlank @Size(max = 64) String version) {
        repositories.end(workspace, connectionId, nativeId, version);
    }
}
