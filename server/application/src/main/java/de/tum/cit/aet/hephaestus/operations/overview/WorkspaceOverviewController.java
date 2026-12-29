package de.tum.cit.aet.hephaestus.operations.overview;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.time.TimeRangeFilterParams;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.MentoringActivityDTO;
import de.tum.cit.aet.hephaestus.reviews.review.WorkspaceActivity;
import de.tum.cit.aet.hephaestus.reviews.spi.MentoringParticipants;
import de.tum.cit.aet.hephaestus.reviews.spi.MentoringRunDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/overview")
@RequiredArgsConstructor
@Tag(name = "Workspace overview")
public class WorkspaceOverviewController {

    private final WorkspaceOverviewService overview;
    private final WorkspaceActivity runs;
    private final MentoringParticipants participants;
    private final Clock clock;

    @GetMapping("/mentoring/runs")
    @RequireAtLeastWorkspaceAdmin
    @Operation(
            operationId = "listMentoringRuns",
            summary = "List workspace mentoring runs without conversation content")
    public OffsetPageDTO<MentoringRunDTO> mentoringRuns(
            WorkspaceContext workspace,
            @ParameterObject TimeRangeFilterParams range,
            @RequestParam(defaultValue = "false") boolean allTime,
            @RequestParam(required = false) MentoringRunDTO.@Nullable Source source,
            @RequestParam(required = false) MentoringRunDTO.@Nullable Status status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        var period = allTime
                ? new TimeRange(Instant.EPOCH, clock.instant())
                : range.toRange(clock).utcDays();
        return OffsetPageDTO.from(participants.mentoringRuns(
                workspace.id(), period.from(), period.to(), source, status, PageRequest.of(page, size)));
    }

    @GetMapping("/mentoring")
    @RequireAtLeastWorkspaceAdmin
    @Operation(
            operationId = "getMentoringActivity",
            summary = "Read workspace runs, mentoring activity and practice tests for the period")
    public MentoringActivityDTO mentoring(
            WorkspaceContext workspace,
            @ParameterObject TimeRangeFilterParams range,
            @RequestParam(defaultValue = "false") boolean allTime,
            @RequestParam(defaultValue = "false") boolean hourly) {
        var period = allTime
                ? new TimeRange(Instant.EPOCH, clock.instant())
                : range.toRange(clock).utcDays();
        if (hourly) {
            TimeRangeFilterParams.requireSingleDay(period);
        }
        return runs.mentoring(workspace.id(), period.from(), period.to(), hourly);
    }

    @GetMapping
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getWorkspaceOverview", summary = "Read the workspace overview")
    public WorkspaceOverviewDTO getWorkspaceOverview(WorkspaceContext workspace) {
        return overview.overview(workspace, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/attention")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getWorkspaceOverviewAttention", summary = "Check if a workspace needs an admin")
    public boolean getWorkspaceOverviewAttention(WorkspaceContext workspace) {
        return overview.needsAttention(
                workspace, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
