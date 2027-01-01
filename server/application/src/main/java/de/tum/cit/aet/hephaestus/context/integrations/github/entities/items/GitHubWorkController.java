package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkAnswers.GitHubIssueRowDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkAnswers.GitHubPullRequestRowDTO;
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

/** The pull requests and issues of GitHub, in its own words. */
@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/github")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class GitHubWorkController {
    private final GitHubWorkLists lists;
    private final AdmittedWorkService work;
    private final GitHubWorkDetailReader details;

    /** The filters, for the API description. The read takes them from all parameters, so that it can refuse others. */
    public record GitHubWorkQueryParams(
            @Nullable @Schema(description = "Ids of organizations, as the list of organizations gives them")
            List<String> organization,

            @Nullable @Schema(description = "Ids of repositories, as the list of repositories gives them")
            List<String> repository,

            @Nullable
            @Schema(
                    description =
                            "Ids of teams, as the list of teams gives them: work of a member, in a repository that the team has access to. The teams inside a team count too")
            List<String> team,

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
                            "Words in the title, in the name of the repository with the number, or in the name of a person of the work")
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
                    description = "Only pull requests that have this step")
            String measure) {}

    @GetMapping("/pull-requests")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(
            operationId = "listGitHubPullRequests",
            summary = "List the pull requests that you can open in GitHub",
            description =
                    "A filter that GitHub does not have is refused. A person or a place that you cannot see answers 404, the same as one that does not exist.")
    public CursorPageDTO<GitHubPullRequestRowDTO> listGitHubPullRequests(
            WorkspaceContext workspace,
            @ParameterObject GitHubWorkQueryParams keys,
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

    @GetMapping("/pull-requests/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(operationId = "getGitHubPullRequest", summary = "Read one pull request and its related work")
    public ResponseEntity<GitHubWorkPageDTO> getGitHubPullRequest(
            WorkspaceContext workspace,
            @PathVariable String itemId,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        if (!parameters.isEmpty()) throw new InvalidInputException("A single item takes no filters.");
        return page(workspace, itemId, ScmItemEvents.PULL_REQUEST);
    }

    @GetMapping("/insights")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(
            operationId = "getGitHubInsights",
            summary = "Count work that you can open in GitHub",
            description =
                    "A period selects openings unless you choose another stage. Without a period, weeks show openings in the last 12 calendar weeks.")
    public GitHubInsightsDTO getGitHubInsights(
            WorkspaceContext workspace,
            @ParameterObject GitHubWorkQueryParams keys,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return lists.insights(workspace.id(), PersonAct.fromPrincipal(), parameters);
    }

    @GetMapping("/issues")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(
            operationId = "listGitHubIssues",
            summary = "List the issues that you can open in GitHub",
            description =
                    "A filter that GitHub does not have is refused. A person or a place that you cannot see answers 404, the same as one that does not exist.")
    public CursorPageDTO<GitHubIssueRowDTO> listGitHubIssues(
            WorkspaceContext workspace,
            @ParameterObject GitHubWorkQueryParams keys,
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
    @Operation(operationId = "getGitHubIssue", summary = "Read one issue and its related work")
    public ResponseEntity<GitHubWorkPageDTO> getGitHubIssue(
            WorkspaceContext workspace,
            @PathVariable String itemId,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        if (!parameters.isEmpty()) throw new InvalidInputException("A single item takes no filters.");
        return page(workspace, itemId, ScmItemEvents.ISSUE);
    }

    /** A pull request at the address of an issue is not there, and an issue at the address of a pull request neither. */
    private ResponseEntity<GitHubWorkPageDTO> page(WorkspaceContext workspace, String itemId, ItemKind kind) {
        var opened = work.open(
                workspace.id(),
                PersonAct.fromPrincipal(),
                itemId,
                IntegrationKind.GITHUB,
                kind,
                root -> details.detail(root.item(), root.accountId(), root.reference(), root.revision()));
        var found = opened.content();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new GitHubWorkPageDTO(
                        opened.work(),
                        Objects.requireNonNull(found.github()),
                        found.history(),
                        found.earlier() ? true : null));
    }
}
