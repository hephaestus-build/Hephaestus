package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.time.TimeRangeFilterParams;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Workspace-admin LLM spend rollup: what this workspace spent this month (or a past month),
 * by job type and day, plus the status of both purses.
 *
 * <p>Read-only; the workspace's own cap is written through {@link WorkspaceLlmBudgetController}.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/llm/usage")
@Tag(name = "LLM Usage", description = "Per-workspace LLM spend rollup and budget status")
@Validated
@RequiredArgsConstructor
public class LlmUsageController {

    private final LlmUsageService llmUsageService;

    private final Clock clock;
    private final LlmUsageProperties usageProperties;

    @GetMapping("/period")
    @Operation(
            summary = "Read confirmed workspace AI spend by model and payer for whole UTC days",
            operationId = "getPeriodUsage")
    @RequireAtLeastWorkspaceAdmin
    public PeriodUsageDTO period(
            WorkspaceContext workspace,
            @ParameterObject TimeRangeFilterParams range,
            @RequestParam(defaultValue = "false") boolean allTime,
            @RequestParam(defaultValue = "false") boolean hourly) {
        return readPeriod(workspace, range, allTime, hourly, false);
    }

    @GetMapping("/breakdown")
    @Operation(summary = "Break down charges by practice, kind of work and review", operationId = "getUsageBreakdown")
    @RequireWorkspaceAdminMembership
    public PeriodUsageDTO breakdown(
            WorkspaceContext workspace,
            @ParameterObject TimeRangeFilterParams range,
            @RequestParam(defaultValue = "false") boolean allTime,
            @RequestParam(defaultValue = "false") boolean hourly) {
        return readPeriod(workspace, range, allTime, hourly, true);
    }

    private PeriodUsageDTO readPeriod(
            WorkspaceContext workspace, TimeRangeFilterParams range, boolean allTime, boolean hourly, boolean details) {
        var retained = clock.instant().minus(usageProperties.retention());
        var window = allTime
                ? new TimeRange(retained, clock.instant())
                : range.toRange(clock).utcDays();
        if (hourly) {
            TimeRangeFilterParams.requireSingleDay(window);
        }
        return llmUsageService.period(
                workspace.id(), window, allTime || window.from().isBefore(retained), hourly, details);
    }

    @GetMapping("/recent-models")
    @Operation(summary = "Closed calls by model in the last seven days", operationId = "listRecentModelUsage")
    @RequireAtLeastWorkspaceAdmin
    public List<RecentModelUsageDTO> recentModels(WorkspaceContext workspace) {
        return llmUsageService.recentModels(workspace.id(), clock.instant());
    }

    @GetMapping
    @Operation(summary = "Get the workspace's LLM usage report for one month", operationId = "getLlmUsageReport")
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<WorkspaceLlmUsageReportDTO> getReport(
            WorkspaceContext workspaceContext,
            @RequestParam(required = false)
                    @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])", message = "month must be ISO yyyy-MM")
                    @Nullable
                    String month) {
        YearMonth target = month != null ? YearMonth.parse(month) : YearMonth.now(ZoneOffset.UTC);
        return ResponseEntity.ok(llmUsageService.getWorkspaceReport(workspaceContext.id(), target));
    }
}
