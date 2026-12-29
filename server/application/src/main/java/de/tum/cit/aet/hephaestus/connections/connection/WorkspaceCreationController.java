package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceCreation;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceProvidersDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaces;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "workspace-registry")
@ConditionalOnServerRole
@RequestMapping("/workspaces")
@RequiredArgsConstructor
@Validated
@PreAuthorize("isAuthenticated()")
public class WorkspaceCreationController {

    private final PublicApiUrls publicApiUrls;
    private final NewWorkspaces workspaces;
    private final WorkspaceCreationService workspaceCreation;
    private final WorkspaceQueryService workspaceQueryService;

    @RateLimited(RateLimit.OPEN_REQUEST)
    @GetMapping("/providers")
    @Operation(
            summary = "List available workspace creation providers",
            description = "Returns available workspace providers with their configuration. Public"
                    + " endpoint — no authentication required.")
    @SecurityRequirements
    @PreAuthorize("permitAll()")
    public ResponseEntity<WorkspaceProvidersDTO> getProviders() {
        return ResponseEntity.ok(workspaceCreation.providers());
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @RequireWorkspaceCreation
    @RequiresRecentSignIn(refusal = "WORKSPACE_CREATION_WITH_TOKEN")
    @Operation(summary = "Create a new workspace")
    @ApiResponse(
            responseCode = "201",
            description = "Workspace created",
            headers =
                    @Header(
                            name = HttpHeaders.LOCATION,
                            description = "The address of the workspace",
                            required = true,
                            schema = @Schema(type = "string", format = "uri")),
            content = @Content(schema = @Schema(implementation = WorkspaceDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description =
                    "The request is not valid. `errors` names each field to correct, or `detail` gives the reason.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "403",
            description =
                    "Only an instance admin may create a workspace here, the account has no link to the provider, or the"
                            + " provider is not enabled, or the account needs a recent sign-in",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The slug is taken, or the account does not have exactly one link to the server of the provider",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description =
                    "The provider refused the token, or did not find the account or a repository. Nothing was created.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "The provider gave no answer that confirms or refuses the token. Nothing was created.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The provider limits requests; Retry-After says when to try again. Nothing was created.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    public ResponseEntity<WorkspaceDTO> createWorkspace(@Valid @RequestBody CreateWorkspaceRequestDTO request) {
        workspaces.requireCreationPasskey();
        return created(workspaceCreation.create(request));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping("/providers/without-source")
    @RequireWorkspaceCreation
    @RequiresRecentSignIn(refusal = "WORKSPACE_CREATION_WITH_TOKEN")
    @Operation(summary = "Create a workspace without a Git source")
    @ApiResponse(responseCode = "201", description = "Workspace created")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    public ResponseEntity<WorkspaceDTO> createWorkspaceWithoutSource(
            @Valid @RequestBody CreateWorkspaceWithoutSourceRequestDTO request) {
        workspaces.requireCreationPasskey();
        return created(workspaceCreation.createWithoutSource(request));
    }

    private ResponseEntity<WorkspaceDTO> created(long id) {
        WorkspaceDTO created = workspaceQueryService.createdWorkspace(id);
        return ResponseEntity.created(publicApiUrls.uri("/workspaces/{workspaceSlug}", created.workspaceSlug()))
                .body(created);
    }
}
