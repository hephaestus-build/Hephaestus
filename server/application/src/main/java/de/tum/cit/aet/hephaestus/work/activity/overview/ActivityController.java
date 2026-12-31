package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityFacetsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPeopleDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Set;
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

/**
 * Repository contributions and open work. Members read the activity of the monitored repositories that every
 * member may read on the provider (ADR 0093 decision 1). Each member reads their own open work.
 */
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
public class ActivityController {

    private final ActivityPeopleService peopleService;

    @GetMapping("/people")
    @Operation(
            operationId = "getActivityPeople",
            summary = "Count each contributor and automation account in one response")
    @ApiResponse(responseCode = "200", description = "Contributors counted")
    public ResponseEntity<ActivityPeopleDTO> getActivityPeople(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo) {
        return ResponseEntity.ok(
                peopleService.people(workspaceContext.id(), range, team, repo == null ? Set.of() : repo));
    }

    @GetMapping("/facets")
    @Operation(
            operationId = "getActivityFacets",
            summary = "List the repositories and teams that activity can be narrowed to",
            description = "The same lists the people read carries, without counting anyone. No period, team or"
                    + " repository changes them.")
    @ApiResponse(responseCode = "200", description = "Repositories and teams listed")
    public ResponseEntity<ActivityFacetsDTO> getActivityFacets(WorkspaceContext workspaceContext) {
        return ResponseEntity.ok(peopleService.facets(workspaceContext.id()));
    }

    @GetMapping("/me")
    @Operation(operationId = "getOwnActivity", summary = "Read your activity in this workspace")
    @ApiResponse(responseCode = "200", description = "Your activity returned")
    public ResponseEntity<ActivityPersonDetailDTO> getOwnActivity(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo) {
        return ResponseEntity.ok(
                peopleService.ownActivity(workspaceContext.id(), range, team, repo == null ? Set.of() : repo));
    }
}
