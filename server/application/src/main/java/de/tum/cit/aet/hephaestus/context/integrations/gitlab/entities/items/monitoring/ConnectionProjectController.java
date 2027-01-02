package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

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
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
 * The projects that one GitLab connection reads or has paused. An admin sees the path and the ID of a project here, and
 * never how much work is in it.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/projects")
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
@Tag(name = "GitLab projects", description = "The projects that a GitLab connection reads")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The workspace has no GitLab connection with this ID, or it does not include this project",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionProjectController {
    private static final String INGESTION =
            "which projects are read is ingestion scope, not a control that gates delivery; not recorded";

    private final ConnectionProjectService projects;

    @GetMapping
    @Operation(operationId = "listConnectionProjects", summary = "List the projects of a GitLab connection")
    @ApiResponse(
            responseCode = "200",
            description = "Each included project, also one that is paused or that GitLab does not show anymore")
    public ConnectionProjectListDTO listConnectionProjects(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        return projects.list(workspace.id(), connectionId);
    }

    @PatchMapping
    @Operation(
            operationId = "updateConnectionProjects",
            summary = "Choose whether a GitLab connection includes projects that GitLab adds to the group later")
    @ApiResponse(responseCode = "200", description = "The list after the change")
    @ApiResponse(
            responseCode = "400",
            description = "The choice is absent",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PROJECT_SELECTION")
    public ConnectionProjectListDTO updateConnectionProjects(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody UpdateConnectionProjectsRequestDTO request) {
        return projects.includeNew(workspace, connectionId, request.newProjects());
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/available")
    @Operation(
            operationId = "listAvailableConnectionProjects",
            summary = "Ask GitLab for the projects that the connection can read and does not include")
    @ApiResponse(
            responseCode = "200",
            description =
                    "One page of GitLab without the included and paused projects. A page can be empty before the last one. The answer is not cached")
    @ApiResponse(
            responseCode = "400",
            description = "The search is too long, or the cursor names no page",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "GitLab refuses the token of the connection, or does not find the group",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "GitLab did not answer",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "GitLab limits requests at the moment",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<CursorPageDTO<AvailableProjectDTO>> listAvailableConnectionProjects(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @RequestParam(required = false) @Nullable @Size(max = 200) String q,
            @Parameter(description = "ID of a group in Hephaestus; its subgroups are included")
                    @RequestParam(required = false)
                    @Nullable
                    @Positive
                    Long groupId,
            @RequestParam(required = false) @Nullable @Size(max = 20) String cursor) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(projects.available(workspace.id(), connectionId, q, groupId, cursor));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping
    @Operation(
            operationId = "includeConnectionProjects",
            summary = "Include projects in what a GitLab connection reads")
    @ApiResponse(responseCode = "200", description = "Each project of the request, included or refused")
    @ApiResponse(
            responseCode = "400",
            description = "The request names no project, too many, or one without an ID or a path",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = INGESTION)
    public IncludedProjectsDTO includeConnectionProjects(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody IncludeProjectsRequestDTO request) {
        return projects.include(workspace, connectionId, request.projects());
    }

    @GetMapping("/{nativeId}")
    @Operation(
            operationId = "getConnectionProject",
            summary = "Read one project of a GitLab connection, and what its end removes")
    @ApiResponse(responseCode = "200", description = "The project")
    public ConnectionProjectDetailDTO getConnectionProject(
            WorkspaceContext workspace, @PathVariable long connectionId, @PathVariable String nativeId) {
        return projects.one(workspace.id(), connectionId, nativeId);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PatchMapping("/{nativeId}")
    @Operation(
            operationId = "updateConnectionProject",
            summary = "Pause or resume a project, or choose this connection to review and write in it",
            description = "A pause keeps the work. A resume asks GitLab. A review that started keeps its connection.")
    @ApiResponse(responseCode = "200", description = "The project after the change")
    @ApiResponse(
            responseCode = "400",
            description = "The request names no change, or more than one",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The connection is not active, GitLab does not show the project to it, or the project changed at the same time",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    // Records the choice of the acting connection. A pause or a resume is ingestion scope and is not recorded.
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REPOSITORY_CONNECTION")
    public ConnectionProjectDTO updateConnectionProject(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable String nativeId,
            @Valid @RequestBody UpdateConnectionProjectRequestDTO request) {
        return request.paused() == null
                ? projects.act(
                        workspace.id(),
                        connectionId,
                        nativeId,
                        SecurityUtils.getCurrentAccountId().orElseThrow())
                : projects.pause(workspace, connectionId, nativeId, request.paused());
    }

    @RecentSignInExempt(reason = "a workspace admin can include the project again, and the next sync restores its work")
    @DeleteMapping("/{nativeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "endConnectionProject",
            summary = "End a paused project and remove its work from Hephaestus",
            description = "A project that was never imported needs no pause.")
    @ApiResponse(responseCode = "204", description = "The connection does not include the project anymore")
    @ApiResponse(
            responseCode = "400",
            description = "The version is absent",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection is not active, or the project is not paused or was paused again since",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    // Records the removal of kept work. A project that was never imported has none.
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "STOPPED_PROJECT_WORK")
    public void endConnectionProject(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @PathVariable String nativeId,
            @RequestParam @NotBlank @Size(max = 64) String version) {
        projects.end(workspace, connectionId, nativeId, version);
    }
}
