package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkAnswers.GitLabIssueRowDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkAnswers.GitLabMergeRequestRowDTO;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.ToolWork;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The merge requests and issues of GitLab, in its own words. */
@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/gitlab")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class GitLabWorkController {
    private final GitLabWorkLists lists;
    private final AdmittedWorkService work;
    private final GitLabWorkDetailReader details;

    /** The filters, for the API description. The read takes them from all parameters, so that it can refuse others. */
    public record GitLabWorkQueryParams(
            @Nullable
            @Schema(
                    description =
                            "Ids of groups, as the list of groups gives them: the work in the projects of the group and of its subgroups")
            List<String> group,

            @Nullable @Schema(description = "Ids of projects, as the list of projects gives them")
            List<String> project,

            @Nullable @Schema(description = "Names of labels")
            List<String> label,

            @Nullable @Schema(description = "Titles of milestones")
            List<String> milestone,

            @Nullable
            @ArraySchema(
                    schema =
                            @Schema(
                                    allowableValues = {
                                        "draft", "changes", "failed", "review", "merge", "open", "merged", "closed"
                                    }),
                    arraySchema = @Schema(description = "An issue is only `open` or `closed`"))
            List<String> status,

            @Nullable @Schema(description = "Keys of people, or `me`")
            List<String> person,

            @Nullable
            @Schema(
                    allowableValues = {"author", "reviewer", "team-reviewer", "reviewed", "assignee"},
                    description = "What the person is to the work. An issue has only `author` and `assignee`")
            String role,

            @Nullable
            @Schema(
                    description =
                            "Words in the title, in the name of the project with the number, or in the name of a person of the work")
            String q,

            @Nullable @Schema(description = "First UTC day of the period")
            String from,

            @Nullable @Schema(description = "The UTC day after the last day of the period")
            String to,

            @Nullable
            @Schema(
                    allowableValues = {"opened", "review", "merged"},
                    description = "What the period is about; without it, the latest change. For issues, choose opened")
            String stage,

            @Nullable
            @Schema(
                    allowableValues = {"first-review", "merge"},
                    description = "Only merge requests that have this step")
            String measure) {}

    @GetMapping("/merge-requests")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(
            operationId = "listGitLabMergeRequests",
            summary = "List the merge requests that you can open in GitLab",
            description =
                    "A filter that GitLab does not have is refused. A person or a place that you cannot see answers 404, the same as one that does not exist.")
    public CursorPageDTO<GitLabMergeRequestRowDTO> listGitLabMergeRequests(
            WorkspaceContext workspace,
            @ParameterObject GitLabWorkQueryParams keys,
            @RequestParam(required = false)
                    @Nullable
                    @Parameter(
                            description =
                                    "`-lastEventAt`, the default: latest change first. `openedAt`: oldest opening first")
                    String sort,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return lists.changes(
                workspace.id(), PersonAct.fromPrincipal(), parameters, new ToolWork.Paging(sort, cursor, size));
    }

    @GetMapping("/merge-requests/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(operationId = "getGitLabMergeRequest", summary = "Read one merge request and its related work")
    public ResponseEntity<GitLabWorkPageDTO> getGitLabMergeRequest(
            WorkspaceContext workspace,
            @PathVariable String itemId,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        if (!parameters.isEmpty()) throw new InvalidInputException("A single item takes no filters.");
        return page(workspace, itemId, ScmItemEvents.MERGE_REQUEST);
    }

    @GetMapping("/insights")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(
            operationId = "getGitLabInsights",
            summary = "Count work that you can open in GitLab",
            description =
                    "A period selects openings unless you choose another stage. Without a period, weeks show openings in the last 12 calendar weeks.")
    public GitLabInsightsDTO getGitLabInsights(
            WorkspaceContext workspace,
            @ParameterObject GitLabWorkQueryParams keys,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return lists.insights(workspace.id(), PersonAct.fromPrincipal(), parameters);
    }

    @GetMapping("/issues")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(
            operationId = "listGitLabIssues",
            summary = "List the issues that you can open in GitLab",
            description =
                    "A filter that GitLab does not have is refused. A person or a place that you cannot see answers 404, the same as one that does not exist.")
    public CursorPageDTO<GitLabIssueRowDTO> listGitLabIssues(
            WorkspaceContext workspace,
            @ParameterObject GitLabWorkQueryParams keys,
            @RequestParam(required = false)
                    @Nullable
                    @Parameter(
                            description =
                                    "`-lastEventAt`, the default: latest change first. `openedAt`: oldest opening first")
                    String sort,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return lists.issues(
                workspace.id(), PersonAct.fromPrincipal(), parameters, new ToolWork.Paging(sort, cursor, size));
    }

    @GetMapping("/issues/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(operationId = "getGitLabIssue", summary = "Read one issue and its related work")
    public ResponseEntity<GitLabWorkPageDTO> getGitLabIssue(
            WorkspaceContext workspace,
            @PathVariable String itemId,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        if (!parameters.isEmpty()) throw new InvalidInputException("A single item takes no filters.");
        return page(workspace, itemId, ScmItemEvents.WORK_ITEM);
    }

    /** A merge request at the address of an issue is not there, and an issue at the address of a merge request neither. */
    private ResponseEntity<GitLabWorkPageDTO> page(WorkspaceContext workspace, String itemId, ItemKind kind) {
        var opened = work.open(
                workspace.id(),
                PersonAct.fromPrincipal(),
                itemId,
                IntegrationKind.GITLAB,
                kind,
                root -> details.detail(root.item(), root.accountId(), root.reference(), root.revision()));
        var found = opened.content();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new GitLabWorkPageDTO(
                        opened.work(),
                        Objects.requireNonNull(found.gitlab()),
                        found.history(),
                        found.earlier() ? true : null));
    }
}
