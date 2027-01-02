package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkCountsDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkDurationsDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkOverviewDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work")
@RequiredArgsConstructor
public class WorkItemController {
    private final WorkReads reads;
    private final WorkOverview overview;

    /**
     * The keys of a question, for the API description. Each read takes the question from all parameters of the request
     * instead, so that it can refuse a key that is not listed here.
     */
    public record WorkItemQueryParams(
            @Nullable
            @Schema(
                    allowableValues = {"items", "activity"},
                    description =
                            "`items`, the default, is stored work as it is now. `activity` is the work on which something happened from `from` to `to`, in every tool")
            String of,

            @Nullable @Schema(description = "Tools, such as `github`: the work of all their connections")
            List<String> tool,

            @Nullable @Schema(description = "Types of work: the tool and its name, such as `github.pull_request`")
            List<String> type,

            @Nullable
            @ArraySchema(
                    schema =
                            @Schema(
                                    allowableValues = {
                                        "draft", "changes", "failed", "review", "merge", "open", "merged", "closed"
                                    }),
                    arraySchema =
                            @Schema(
                                    description =
                                            "Each item has exactly one. `open` is open work that waits for nothing known"))
            List<String> status,

            @Nullable
            @Schema(
                    description =
                            "Ids of GitHub repositories, as the list of repositories gives them. One that you cannot read has no work here, the same as one that does not exist")
            List<String> repository,

            @Nullable
            @Schema(
                    description =
                            "Ids of GitLab projects, as the list of projects gives them. With `repository` too, the work of both")
            List<String> project,

            @Nullable
            @Schema(
                    description =
                            "Ids of GitHub teams, as the list of teams gives them: work of a member, in a repository that the team has access to. The teams inside a team count too. One that you cannot see has no work here, the same as one that does not exist")
            List<String> team,

            @Nullable
            @Schema(
                    description =
                            "Ids of GitLab groups, as the list of groups gives them: the work in the projects of the group and of its subgroups. With `team` too, the work of both")
            List<String> group,

            @Nullable @Schema(description = "Keys of people, or `me`")
            List<String> person,

            @Nullable
            @Schema(
                    description =
                            "Words in the title, in the name of the repository with the number, or in the name of a person of the work. Only pull requests, merge requests and issues can be searched")
            String q,

            @Nullable
            @Schema(
                    allowableValues = {"author", "reviewer", "team-reviewer", "reviewed", "assignee"},
                    description =
                            "What the person is to the work. With `status=review`, `reviewer` is somebody whose review is still requested. `team-reviewer` takes only `person=me`: open GitHub pull requests that ask one of your teams for a review and not you by name, without your own, drafts, and those that you approved or requested changes on")
            String role,

            @Nullable @Schema(description = "First UTC day of the period")
            String from,

            @Nullable @Schema(description = "The UTC day after the last day of the period")
            String to,

            @Nullable @Schema(allowableValues = {"opened", "review", "merged"})
            String stage,

            @Nullable
            @Schema(
                    allowableValues = {"first-review", "merge"},
                    description = "Only items that have this step")
            String measure,

            @Nullable
            @Schema(
                    description =
                            "With `of=activity`: only this activity, by the measure that the list of tools gives, such as `PULL_REQUEST_MERGED`")
            String event) {}

    /** The question of the overview. Each tool answers it for itself. */
    public record WorkOverviewQueryParams(
            @Nullable @Schema(description = "Only these tools, such as `github`")
            List<String> tool,

            @Nullable @Schema(description = "Keys of people, or `me`")
            List<String> person,

            @NonNull @Schema(description = "First UTC day of the period")
            String from,

            @NonNull @Schema(description = "The UTC day after the last day of the period")
            String to) {}

    /** The question of a duration. It has no person and no role: ADR 0202 rule 3 allows no time of one person's work. */
    public record WorkDurationQueryParams(
            @Nullable @Schema(description = "Tools, such as `github`: the work of all their connections")
            List<String> tool,

            @Nullable @Schema(description = "Types of work: the tool and its name, such as `github.pull_request`")
            List<String> type,

            @Nullable
            @ArraySchema(
                    schema =
                            @Schema(
                                    allowableValues = {
                                        "draft", "changes", "failed", "review", "merge", "open", "merged", "closed"
                                    }))
            List<String> status,

            @Nullable @Schema(description = "First UTC day of the period")
            String from,

            @Nullable @Schema(description = "The UTC day after the last day of the period")
            String to,

            @Nullable @Schema(allowableValues = {"opened", "review", "merged"})
            String stage,

            @Nullable
            @Schema(
                    allowableValues = {"first-review", "merge"},
                    description = "The step to measure. The request must name one")
            String measure) {}

    @GetMapping("/overview")
    @RateLimited(RateLimit.WORK_READ)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getWorkOverview",
            summary =
                    "Show the work of a period: the numbers and the open work of each tool, and the latest items of all tools",
            description = "A tool in which you can read nothing is not in the answer.")
    public WorkOverviewDTO getWorkOverview(
            WorkspaceContext workspace,
            @ParameterObject WorkOverviewQueryParams keys,
            @RequestParam(defaultValue = "10") @Parameter(description = "Items in the one list of all tools, 1 to 50")
                    int size,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return overview.read(workspace.id(), PersonAct.fromPrincipal(), parameters, size);
    }

    @GetMapping("/items")
    @RateLimited(RateLimit.WORK_READ)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listWorkItems",
            summary = "List the work that a query selects and that you can open in its tool",
            description =
                    "It needs a tool, a type, a repository or project, a team or group, a status, a person or words to search for. Work that two connections import is one item. Without `of=activity`, a list without a type holds pull requests, merge requests and issues, and threads, documents and boards take only their type.")
    public CursorPageDTO<WorkItemRowDTO> listWorkItems(
            WorkspaceContext workspace,
            @ParameterObject WorkItemQueryParams keys,
            @RequestParam(required = false)
                    @Nullable
                    @Parameter(
                            description =
                                    "`-lastEventAt`, the default: latest change first. `openedAt`: oldest opening first")
                    String sort,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return reads.list(
                workspace.id(),
                PersonAct.fromPrincipal(),
                WorkItemQuery.parse(parameters, Set.of("sort", "cursor", "size")),
                sort,
                cursor,
                size);
    }

    @GetMapping("/counts")
    @RateLimited(RateLimit.WORK_READ)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getWorkCounts",
            summary = "Count the work that a query selects; each number carries the query that lists its items")
    public WorkCountsDTO getWorkCounts(
            WorkspaceContext workspace,
            @ParameterObject WorkItemQueryParams keys,
            @RequestParam(required = false)
                    @Nullable
                    @Parameter(
                            description =
                                    "One or two of type, status, person, stage, event, day, week. Activity has no status and no stage, and only activity has an event")
                    List<String> by,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return reads.counts(
                workspace.id(),
                PersonAct.fromPrincipal(),
                WorkItemQuery.parse(parameters, Set.of("by")),
                by == null ? List.of() : by);
    }

    @GetMapping("/durations")
    @RateLimited(RateLimit.WORK_READ)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getWorkDurations",
            summary = "Give the median and quartiles of a step for the work that a query selects, never for one person")
    public WorkDurationsDTO getWorkDurations(
            WorkspaceContext workspace,
            @ParameterObject WorkDurationQueryParams keys,
            @RequestParam(required = false) @Nullable @Parameter(description = "Only type") List<String> by,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return reads.durations(
                workspace.id(),
                PersonAct.fromPrincipal().requireSelf(),
                WorkItemQuery.parse(parameters, Set.of("by")),
                by == null ? List.of() : by);
    }
}
