package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.ReviewRequestOutcomeDTO;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequiredArgsConstructor
public class RunHistoryController {
    private final RunHistory history;
    private final RunPageAccess pages;
    private final RunUpdates updates;

    /** The review of the run decides who reads it: an admin of the workspace, or the person whose work it is about. */
    private static RunHistory.Reader reader(WorkspaceContext ws) {
        return RunHistory.Reader.of(ws.id(), PersonAct.fromPrincipal(), true, () -> true);
    }

    @GetMapping("/runs")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "listRuns", summary = "List workflow runs for reviews and tests")
    public OffsetPageDTO<RunSummaryDTO> list(
            WorkspaceContext ws,
            @RequestParam(required = false) @Nullable UUID reviewId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return history.list(ws.id(), reader(ws).account(), reviewId, page, size);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/runs/{run}/events")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "listRunEvents", summary = "Read recorded run events after a position")
    public CursorPageDTO<RunEventDTO> events(
            WorkspaceContext ws,
            @PathVariable UUID run,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return history.events(reader(ws), run, cursor, size);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/runs/{run}/steps/{path}")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "getStep", summary = "Read a step by its recorded detail ID")
    public RunDetailDTO step(WorkspaceContext ws, @PathVariable UUID run, @PathVariable String path) {
        return history.step(reader(ws), run, path);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/runs/{run}/evidence/{id}")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "getEvidence", summary = "Read the recorded evidence coverage of a target")
    public RunDetailDTO evidence(WorkspaceContext ws, @PathVariable UUID run, @PathVariable UUID id) {
        return history.evidence(reader(ws), run, id);
    }

    @Hidden
    @RateLimited(RateLimit.WORK_READ)
    @GetMapping(value = "/runs/{run}/live", produces = "text/event-stream")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    public SseEmitter live(WorkspaceContext ws, @PathVariable UUID run, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        return updates.subscribe(reader(ws), run);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/runs/{run}/page")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "getRunPage", summary = "Read the workflow pinned to a run")
    public RunPageDataDTO page(WorkspaceContext ws, @PathVariable UUID run) {
        return pages.page(reader(ws), run);
    }

    @PostMapping("/runs/{run}/stop")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "stopMyReview", summary = "Stop a review of your work")
    public void stopMyReview(WorkspaceContext ws, @PathVariable UUID run) {
        PersonAct.fromPrincipal().requireSelf();
        pages.stop(reader(ws), run);
    }

    @PostMapping("/runs/{run}/again")
    @RateLimited(RateLimit.REVIEW_REQUEST)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "repeatMyRun", summary = "Run one Workflow again on the current work")
    public ReviewRequestOutcomeDTO repeatMyRun(WorkspaceContext ws, @PathVariable UUID run) {
        PersonAct.fromPrincipal().requireSelf();
        return pages.again(reader(ws), run);
    }
}
