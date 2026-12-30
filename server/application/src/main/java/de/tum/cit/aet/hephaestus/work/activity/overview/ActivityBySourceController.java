package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivitySourcePeopleDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.OwnActivitySourceDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("isAuthenticated() && @workspaceSecure.isMember()")
@RequestMapping("/activity")
@RequiredArgsConstructor
@Validated
@Tag(name = "Activity", description = "Repository contributions and open work")
@ApiResponse(
        responseCode = "403",
        description = "The caller is not a member of the workspace",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "400",
        description = "A request parameter is not valid",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "Workspace, contributor, team or repository not found",
        content =
                @Content(
                        mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                        schema = @Schema(implementation = ProblemDetail.class)))
public class ActivityBySourceController {
    private final ActivityBySourceService bySource;

    @GetMapping("/by-source")
    @Operation(operationId = "getActivityBySource", summary = "List workspace contributions by source")
    @ApiResponse(responseCode = "200", description = "Contributors counted separately for each source")
    public ResponseEntity<List<ActivitySourcePeopleDTO>> getActivityBySource(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team) {
        return ResponseEntity.ok(bySource.people(workspaceContext.id(), range, team));
    }

    @GetMapping("/me/by-source")
    @Operation(operationId = "getOwnActivityBySource", summary = "List your contributions and open work by source")
    @ApiResponse(responseCode = "200", description = "Your activity for each linked source")
    public ResponseEntity<List<OwnActivitySourceDTO>> getOwnActivityBySource(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team) {
        return ResponseEntity.ok(bySource.own(workspaceContext.id(), range, team));
    }
}
