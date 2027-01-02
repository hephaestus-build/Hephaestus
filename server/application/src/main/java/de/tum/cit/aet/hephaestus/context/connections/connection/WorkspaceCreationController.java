package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceCreation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.NewWorkspaces;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "workspace-registry")
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
@PreAuthorize("isAuthenticated()")
public class WorkspaceCreationController {

    private final PublicApiUrls publicApiUrls;
    private final NewWorkspaces workspaces;
    private final WorkspaceCreationService workspaceCreation;
    private final WorkspaceQueryService workspaceQueryService;

    @RateLimited(RateLimit.OPEN_REQUEST)
    @GetMapping("/tools")
    @Operation(
            summary = "List the code hosts of this instance",
            description =
                    "The code hosts that a workspace can connect, and who may create a workspace. The answer needs no"
                            + " sign-in.")
    @SecurityRequirements
    @PreAuthorize("permitAll()")
    public ResponseEntity<InstanceToolsDTO> getInstanceTools() {
        return ResponseEntity.ok(workspaceCreation.tools());
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping("/workspaces")
    @RequireWorkspaceCreation
    @RequiresRecentSignIn(refusal = "WORKSPACE_CREATION_WITH_TOKEN")
    @Operation(
            summary = "Create a workspace",
            description = "The workspace starts without a connection. Its admin connects tools afterwards.")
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
                    "Only an organization admin may create a workspace here, or the account needs a recent sign-in",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The slug is taken",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_ROLE")
    public ResponseEntity<WorkspaceDTO> createWorkspace(@Valid @RequestBody CreateWorkspaceRequestDTO request) {
        workspaces.requireCreationPasskey();
        long workspace = workspaceCreation.create(request);
        WorkspaceDTO created =
                OrganizationJobs.workspace(workspace).call(() -> workspaceQueryService.workspaceById(workspace));
        return ResponseEntity.created(publicApiUrls.uri("/workspaces/{workspaceSlug}", created.workspaceSlug()))
                .body(created);
    }
}
