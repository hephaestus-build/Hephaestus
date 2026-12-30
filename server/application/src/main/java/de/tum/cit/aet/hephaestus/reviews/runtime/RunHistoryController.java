package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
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

    private static RunHistory.Reader reader(WorkspaceContext ws, @Nullable UUID review) {
        return new RunHistory.Reader(
                ws.id(), SecurityUtils.getCurrentAccountId().orElseThrow(), review, () -> true);
    }

    @GetMapping("/runs")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "listRuns", summary = "List workflow runs and session activity")
    public OffsetPageDTO<RunSummaryDTO> list(
            WorkspaceContext ws,
            @RequestParam(required = false) @Nullable UUID reviewId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return history.list(ws.id(), reader(ws, null).account(), reviewId, page, size);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/runs/{run}/events")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "listRunEvents", summary = "Read recorded run events after a position")
    public CursorPageDTO<RunEventDTO> events(
            WorkspaceContext ws,
            @PathVariable UUID run,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return history.events(reader(ws, null), run, cursor, size);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/runs/{run}/steps/{path}")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "getStep", summary = "Read a step by its recorded detail ID")
    public RunDetailDTO step(WorkspaceContext ws, @PathVariable UUID run, @PathVariable String path) {
        return history.step(reader(ws, null), run, path);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/runs/{run}/evidence/{id}")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "getEvidence", summary = "Read the recorded evidence coverage of a target")
    public RunDetailDTO evidence(WorkspaceContext ws, @PathVariable UUID run, @PathVariable UUID id) {
        return history.evidence(reader(ws, null), run, id);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/my-reviews/{review}/runs/{run}/events")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "listMyRunEvents", summary = "Read the events of a run for your work")
    public CursorPageDTO<RunEventDTO> ownEvents(
            WorkspaceContext ws,
            @PathVariable UUID review,
            @PathVariable UUID run,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size) {
        return history.events(reader(ws, review), run, cursor, size);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/my-reviews/{review}/runs/{run}/steps/{path}")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getMyRunStep", summary = "Read a step of a run for your work")
    public RunDetailDTO ownStep(
            WorkspaceContext ws, @PathVariable UUID review, @PathVariable UUID run, @PathVariable String path) {
        return history.step(reader(ws, review), run, path);
    }

    @Hidden
    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping(value = "/my-reviews/{review}/runs/{run}/live", produces = "text/event-stream")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    public SseEmitter ownLive(
            WorkspaceContext ws, @PathVariable UUID review, @PathVariable UUID run, HttpServletResponse response) {
        return live(reader(ws, review), run, response);
    }

    @Hidden
    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping(value = "/runs/{run}/live", produces = "text/event-stream")
    @RequireWorkspaceAdminMembership
    public SseEmitter adminLive(WorkspaceContext ws, @PathVariable UUID run, HttpServletResponse response) {
        return live(reader(ws, null), run, response);
    }

    private SseEmitter live(RunHistory.Reader reader, UUID run, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        return updates.subscribe(reader, run);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/my-reviews/{review}/runs/{run}/page")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getMyRunPage", summary = "Read the workflow pinned to your run")
    public RunPageDataDTO ownPage(WorkspaceContext ws, @PathVariable UUID review, @PathVariable UUID run) {
        return pages.page(reader(ws, review), run);
    }

    @PostMapping("/my-reviews/{review}/runs/{run}/stop")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "stopMyReview", summary = "Stop a review of your work")
    public void stopMyReview(WorkspaceContext ws, @PathVariable UUID review, @PathVariable UUID run) {
        PersonAct.fromPrincipal().requireSelf();
        pages.stop(reader(ws, review), run);
    }

    @PostMapping("/my-reviews/{review}/runs/{run}/targets/{target}/again")
    @RateLimited(RateLimit.REVIEW_REQUEST)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "repeatMyCheck", summary = "Check one practice again on the current work")
    public ReviewRequestOutcomeDTO repeatMyCheck(
            WorkspaceContext ws, @PathVariable UUID review, @PathVariable UUID run, @PathVariable UUID target) {
        PersonAct.fromPrincipal().requireSelf();
        return pages.again(reader(ws, review), run, target);
    }
}
