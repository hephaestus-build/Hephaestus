package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityFacetsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPeopleDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivitySummaryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkEventDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkListDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.HiddenContributorDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.OpenWorkDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Repository contributions and open work. Members read the activity of the monitored repositories that every
 * member may read on the provider (ADR 0125 decision 11). Each member reads their own open work.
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

    private final ActivityService activityService;
    private final OpenWorkService openWorkService;
    private final ActivityPeopleService peopleService;
    private final ActivityAutomationService automationService;
    private final PublicActivityObjectionService publicObjections;

    @GetMapping("/hidden-contributors")
    @RequireAtLeastWorkspaceAdmin
    @Operation(
            operationId = "listHiddenContributors",
            summary = "List the contributors without a membership whom an admin hid from activity")
    @ApiResponse(responseCode = "200", description = "Hidden contributors listed")
    public List<HiddenContributorDTO> listHiddenContributors(WorkspaceContext workspaceContext) {
        return publicObjections.hiddenContributors(workspaceContext.id());
    }

    @PatchMapping("/people/{userId}/public-visibility")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_VISIBILITY")
    @Operation(
            operationId = "updatePublicActivityObjection",
            summary = "Honor a contributor publication objection, or restore workspace visibility")
    @ApiResponse(responseCode = "204", description = "Contributor visibility updated")
    public ResponseEntity<Void> updatePublicActivityObjection(
            WorkspaceContext workspaceContext, @PathVariable long userId, @RequestParam boolean hidden) {
        publicObjections.hide(workspaceContext.id(), userId, hidden);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/people/{userId}/automation")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "ACTIVITY_AUTOMATION")
    @Operation(
            operationId = "updateActivityAutomation",
            summary = "Treat a contributor as automation, or reset the classification")
    @ApiResponse(responseCode = "204", description = "Automation classification updated")
    public ResponseEntity<Void> updateActivityAutomation(
            WorkspaceContext workspaceContext, @PathVariable long userId, @RequestParam boolean treatAsAutomation) {
        automationService.classify(workspaceContext.id(), userId, treatAsAutomation);
        return ResponseEntity.noContent().build();
    }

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

    @GetMapping("/people/{userId}")
    @Operation(operationId = "getActivityPerson", summary = "Count a contributor by week, type and repository")
    @ApiResponse(responseCode = "200", description = "Contributor activity counted")
    public ResponseEntity<ActivityPersonDetailDTO> getActivityPerson(
            WorkspaceContext workspaceContext,
            @PathVariable long userId,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo) {
        return ResponseEntity.ok(
                peopleService.person(workspaceContext.id(), userId, range, team, repo == null ? Set.of() : repo));
    }

    @GetMapping("/people/{userId}/work")
    @Operation(operationId = "getActivityPersonWork", summary = "List a contributor's work one page at a time")
    @ApiResponse(responseCode = "200", description = "One page of contributor work")
    public ResponseEntity<CursorPageDTO<ActivityWorkDTO>> getActivityPersonWork(
            WorkspaceContext workspaceContext,
            @PathVariable long userId,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo,
            @Valid @ParameterObject ActivityWorkFilterParams work) {
        return ResponseEntity.ok(activityService.personWork(
                workspaceContext.id(), userId, range, team, repo == null ? Set.of() : repo, work));
    }

    @GetMapping("/people/{userId}/work/list")
    @Operation(
            operationId = "getActivityPersonWorkList",
            summary = "List all of a contributor's work in the range at once")
    @ApiResponse(responseCode = "200", description = "The complete list, or none of it when it is too long")
    public ResponseEntity<ActivityWorkListDTO> getActivityPersonWorkList(
            WorkspaceContext workspaceContext,
            @PathVariable long userId,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo,
            @Parameter(description = "Kinds of activity to list (repeatable); omit for every kind")
                    @RequestParam(required = false)
                    @Nullable
                    Set<ActivityKind> kinds) {
        return ResponseEntity.ok(activityService.personWorkList(
                workspaceContext.id(), userId, range, team, repo == null ? Set.of() : repo, kinds));
    }

    @GetMapping("/work")
    @Operation(
            operationId = "getActivityWork",
            summary = "List activity by the pull request or issue it happened on, one page at a time",
            description = "One member's activity when login is given, otherwise everyone's in the workspace or"
                    + " the team. With both, the member's activity within the team's scope. Each pull request or"
                    + " issue is listed once, by its latest activity in the range, newest first.")
    @ApiResponse(responseCode = "200", description = "One page of work")
    public ResponseEntity<CursorPageDTO<ActivityWorkDTO>> getActivityWork(
            WorkspaceContext workspaceContext,
            @RequestParam(required = false) @Nullable String login,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo,
            @ParameterObject ActivityPeopleRangeParams range,
            @Valid @ParameterObject ActivityWorkFilterParams work) {
        return ResponseEntity.ok(
                activityService.work(workspaceContext.id(), login, team, repo == null ? Set.of() : repo, range, work));
    }

    @GetMapping("/work/list")
    @Operation(
            operationId = "getActivityWorkList",
            summary = "List all activity of the workspace or a team in the range at once")
    @ApiResponse(responseCode = "200", description = "The complete list, or none of it when it is too long")
    public ResponseEntity<ActivityWorkListDTO> getActivityWorkList(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo,
            @Parameter(description = "Kinds of activity to list (repeatable); omit for every kind")
                    @RequestParam(required = false)
                    @Nullable
                    Set<ActivityKind> kinds) {
        return ResponseEntity.ok(
                activityService.workList(workspaceContext.id(), team, repo == null ? Set.of() : repo, range, kinds));
    }

    @GetMapping("/summary")
    @Operation(operationId = "getActivitySummary", summary = "Count workspace work by week")
    @ApiResponse(responseCode = "200", description = "The counts for the range and each week with activity")
    public ActivitySummaryDTO getActivitySummary(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo) {
        return activityService.summary(workspaceContext.id(), team, repo == null ? Set.of() : repo, range);
    }

    @GetMapping("/work/{workId}/events")
    @Operation(operationId = "getActivityWorkEvents", summary = "List recorded events on a piece of work in time order")
    @ApiResponse(responseCode = "200", description = "One page of visible events")
    public CursorPageDTO<ActivityWorkEventDTO> getActivityWorkEvents(
            WorkspaceContext workspaceContext,
            @PathVariable @Min(1) long workId,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo,
            @RequestParam(required = false) @Size(max = 128) @Nullable String cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(50) int size) {
        return activityService.workEvents(
                workspaceContext.id(), workId, team, repo == null ? Set.of() : repo, range, cursor, size);
    }

    @GetMapping("/me")
    @Operation(operationId = "getOwnActivity", summary = "Read your activity in this workspace")
    @ApiResponse(responseCode = "200", description = "Your activity returned")
    public ResponseEntity<ActivityPersonDetailDTO> getOwnActivity(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo) {
        return ResponseEntity.ok(peopleService.person(
                workspaceContext.id(), currentActor(), range, team, repo == null ? Set.of() : repo));
    }

    @GetMapping("/me/work")
    @Operation(operationId = "getOwnActivityWork", summary = "List the work on which your activity happened")
    @ApiResponse(responseCode = "200", description = "Your work listed")
    public ResponseEntity<CursorPageDTO<ActivityWorkDTO>> getOwnActivityWork(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo,
            @Valid @ParameterObject ActivityWorkFilterParams work) {
        return ResponseEntity.ok(activityService.personWork(
                workspaceContext.id(), currentActor(), range, team, repo == null ? Set.of() : repo, work));
    }

    @GetMapping("/me/work/list")
    @Operation(operationId = "getOwnActivityWorkList", summary = "List all of your work in the range at once")
    @ApiResponse(responseCode = "200", description = "The complete list, or none of it when it is too long")
    public ResponseEntity<ActivityWorkListDTO> getOwnActivityWorkList(
            WorkspaceContext workspaceContext,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(required = false) @Nullable String team,
            @RequestParam(required = false) @Nullable Set<String> repo,
            @Parameter(description = "Kinds of activity to list (repeatable); omit for every kind")
                    @RequestParam(required = false)
                    @Nullable
                    Set<ActivityKind> kinds) {
        return ResponseEntity.ok(activityService.personWorkList(
                workspaceContext.id(), currentActor(), range, team, repo == null ? Set.of() : repo, kinds));
    }

    private static long currentActor() {
        return CurrentScmIdentityHolder.getUserId()
                .orElseThrow(() -> new EntityNotFoundException("SCM identity", "current account"));
    }

    private static long currentAccount() {
        return SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new EntityNotFoundException("Account", "current account"));
    }

    @GetMapping("/me/open-work")
    @Operation(
            operationId = "getOpenWork",
            summary = "List your open work in this workspace",
            description = "Your review requests, open pull requests and assigned issues, most recently updated first."
                    + " Pull requests carry their reviewers.")
    @ApiResponse(responseCode = "200", description = "Open work listed")
    public ResponseEntity<OpenWorkDTO> getOpenWork(
            WorkspaceContext workspaceContext, @RequestParam(required = false) @Nullable Set<String> repo) {
        return ResponseEntity.ok(openWorkService.openWork(
                workspaceContext.id(), currentActor(), currentAccount(), repo == null ? Set.of() : repo));
    }
}
