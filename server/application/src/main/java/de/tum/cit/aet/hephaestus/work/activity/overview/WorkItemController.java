package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkDurationsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemRowDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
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

    /**
     * The keys of a question, for the API description. Each read takes the question from all parameters of the request
     * instead, so that it can refuse a key that is not listed here.
     */
    public record WorkItemQueryParams(
            @Nullable @Schema(description = "Key of a place; includes the places inside it")
            String place,

            @Nullable @Schema(description = "Key of a person, or `me`")
            String person,

            @Nullable @Schema(allowableValues = {"author", "reviewer", "reviewed", "assignee"})
            String role,

            @Nullable @Schema(description = "First UTC day of the period")
            String from,

            @Nullable @Schema(description = "The UTC day after the last day of the period")
            String to,

            @Nullable @Schema(description = "Key of a tool, as the list of tools gives it")
            String tool,

            @Nullable @Schema(description = "A kind of work, as the list of tools gives it")
            String kind,

            @Nullable @Schema(description = "The tool's own state code in lower case")
            String state,

            @Nullable @Schema(allowableValues = {"opened", "review", "merged"})
            String stage,

            @Nullable @Schema(allowableValues = {"review", "author", "checks"})
            String waits,

            @Nullable @Schema(description = "Key of the person whose review is requested, with waits=review")
            String waitsFor,

            @Nullable @Schema(description = "An ISO 8601 duration such as P7D, with waits=review")
            String olderThan,

            @Nullable
            @Schema(
                    allowableValues = {"draft", "changes", "failed", "review", "merge", "none", "open"},
                    description = "The one thing an open pull or merge request waits for; `open` is every open one")
            String lane,

            @Nullable @Schema(description = "The address of the item in its tool")
            String url,

            @Nullable
            @Schema(
                    allowableValues = {"first-review", "merge"},
                    description = "Only items that have this step")
            String measure) {}

    @GetMapping("/items")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listWorkItems",
            summary = "List the work that a query selects and that you can open in its tool",
            description =
                    "Without a tool and a kind the list holds pull requests, merge requests and issues. Threads, documents and boards take only tool and kind. The counts of the same query give the number of the items.")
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
            @RequestParam(defaultValue = "20") int size,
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
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getWorkCounts",
            summary = "Count the work that a query selects; each number carries the query that lists its items")
    public WorkCountsDTO getWorkCounts(
            WorkspaceContext workspace,
            @ParameterObject WorkItemQueryParams keys,
            @RequestParam(required = false)
                    @Nullable
                    @Parameter(description = "One or two of person, place, tool, kind, state, stage, lane, day, week")
                    List<String> by,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return reads.counts(
                workspace.id(),
                PersonAct.fromPrincipal().requireSelf(),
                WorkItemQuery.parse(parameters, Set.of("by")),
                by == null ? List.of() : by);
    }

    @GetMapping("/durations")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getWorkDurations",
            summary = "Give the median and quartiles of a step for the work that a query selects, never for one person")
    public WorkDurationsDTO getWorkDurations(
            WorkspaceContext workspace,
            @ParameterObject WorkItemQueryParams keys,
            @RequestParam(required = false) @Nullable @Parameter(description = "One or two of place, tool, kind")
                    List<String> by,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        return reads.durations(
                workspace.id(),
                PersonAct.fromPrincipal().requireSelf(),
                WorkItemQuery.parse(parameters, Set.of("by")),
                by == null ? List.of() : by);
    }
}
