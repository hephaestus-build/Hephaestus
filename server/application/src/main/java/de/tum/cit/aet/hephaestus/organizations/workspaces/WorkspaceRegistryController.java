package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/workspaces")
@RequiredArgsConstructor
@Validated
@PreAuthorize("isAuthenticated()")
public class WorkspaceRegistryController {

    private final WorkspaceQueryService workspaceQueryService;

    @GetMapping
    @Operation(summary = "List the team workspaces that you can open")
    @ApiResponse(
            responseCode = "404",
            description = "The organization is unavailable at this address",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "200",
            description = "Workspace list",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = WorkspaceListItemDTO.class))))
    public ResponseEntity<List<WorkspaceListItemDTO>> listWorkspaces() {
        return ResponseEntity.ok(workspaceQueryService.findAccessibleWorkspaceListItems());
    }
}
