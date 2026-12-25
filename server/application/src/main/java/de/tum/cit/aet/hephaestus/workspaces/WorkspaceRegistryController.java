package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceProvidersDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnServerRole
@RequestMapping("/workspaces")
@RequiredArgsConstructor
@Validated
@PreAuthorize("isAuthenticated()")
public class WorkspaceRegistryController {

    private final AdminPasskeyAccess passkeyAccess;
    private final PublicApiUrls publicApiUrls;
    private final WorkspaceCreationService workspaceCreation;
    private final WorkspaceQueryService workspaceQueryService;
    private final WorkspaceProperties workspaceProperties;

    @RateLimited(RateLimit.OPEN_REQUEST)
    @GetMapping("/providers")
    @Operation(
            summary = "List available workspace creation providers",
            description = "Returns available workspace providers with their configuration. Public"
                    + " endpoint — no authentication required.")
    @SecurityRequirements
    @PreAuthorize("permitAll()")
    public ResponseEntity<WorkspaceProvidersDTO> getProviders() {
        return ResponseEntity.ok(workspaceQueryService.getAvailableProviders());
    }

    @GetMapping
    @Operation(summary = "List all workspaces")
    @ApiResponse(
            responseCode = "200",
            description = "Workspace list",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = WorkspaceListItemDTO.class))))
    public ResponseEntity<List<WorkspaceListItemDTO>> listWorkspaces() {
        return ResponseEntity.ok(workspaceQueryService.findAccessibleWorkspaceListItems());
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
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
                            + " provider is not enabled",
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
    public ResponseEntity<WorkspaceDTO> createWorkspace(@Valid @RequestBody CreateWorkspaceRequestDTO request) {
        boolean adminOnly = workspaceProperties.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY;
        if (adminOnly && !SecurityUtils.isSuperAdmin()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "An instance admin must create workspaces on this deployment.");
        }
        passkeyAccess.requireWorkspaceAdmin(false, adminOnly, true);

        Workspace created = workspaceCreation.create(request, adminOnly);

        return ResponseEntity.created(publicApiUrls.uri("/workspaces/{workspaceSlug}", created.getWorkspaceSlug()))
                .body(workspaceQueryService.toWorkspaceDTO(created));
    }
}
