package de.tum.cit.aet.hephaestus.connections.connection.api;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.connections.connection.PatWorkspaceService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.Created;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Creates a workspace that a personal access token connects. The route is not workspace-scoped: the workspace does
 * not exist yet. Its token replacement is {@link WorkspaceTokenController}.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/workspaces")
@RequiredArgsConstructor
@Validated
@PreAuthorize("isAuthenticated()")
@Tag(name = "workspace-registry")
public class PatWorkspaceRegistryController {

    private final AdminPasskeyAccess passkeyAccess;
    private final PublicApiUrls publicApiUrls;
    private final PatWorkspaceService patWorkspaceService;
    private final WorkspaceQueryService workspaceQueryService;
    private final WorkspaceProperties workspaceProperties;

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @Operation(summary = "Create a new workspace")
    @ApiResponse(
            responseCode = "201",
            description = "Workspace created",
            content = @Content(schema = @Schema(implementation = WorkspaceDTO.class)))
    public ResponseEntity<WorkspaceDTO> createWorkspace(
            @Valid @RequestBody CreateWorkspaceRequestDTO createWorkspaceRequest) {
        // Actor gate; per-provider availability is checked where the provider is resolved.
        if (workspaceProperties.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY
                && !SecurityUtils.isSuperAdmin()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "An instance admin must create workspaces on this deployment.");
        }

        passkeyAccess.requireWorkspaceAdmin(
                false, workspaceProperties.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY, true);

        Created created = patWorkspaceService.createWorkspace(createWorkspaceRequest);

        URI location = publicApiUrls.uri(
                "/workspaces/{workspaceSlug}", Objects.requireNonNull(createWorkspaceRequest.workspaceSlug()));

        return ResponseEntity.created(location).body(workspaceQueryService.toWorkspaceDTO(created.row()));
    }
}
