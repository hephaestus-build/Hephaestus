package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@Tag(name = "workspace")
@RequiredArgsConstructor
public class WorkspaceRepositoryListController {
    private final WorkspaceRepositoryListing repositoryListing;

    @GetMapping("/repositories")
    @Operation(
            summary = "List repositories monitored by a workspace",
            description = "Workspace admins can list every monitored repository. Members can list a repository when"
                    + " Hephaestus confirms that every current member can read it on the provider.")
    @ApiResponse(
            responseCode = "200",
            description = "Repository list",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = String.class))))
    public ResponseEntity<List<String>> getRepositoriesToMonitor(
            WorkspaceContext workspaceContext, @RequestParam long connectionId) {
        return ResponseEntity.ok(repositoryListing.names(workspaceContext.id(), connectionId));
    }
}
