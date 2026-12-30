package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequiredArgsConstructor
public class RunHistoryController {
    private final RunHistory history;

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

    @GetMapping("/runs/{run}/steps/{path}")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "getStep", summary = "Read a step by its recorded detail ID")
    public RunDetailDTO step(WorkspaceContext ws, @PathVariable UUID run, @PathVariable String path) {
        return history.step(reader(ws, null), run, path);
    }

    @GetMapping("/runs/{run}/evidence/{id}")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "getEvidence", summary = "Read the recorded evidence coverage of a target")
    public RunDetailDTO evidence(WorkspaceContext ws, @PathVariable UUID run, @PathVariable UUID id) {
        return history.evidence(reader(ws, null), run, id);
    }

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

    @GetMapping("/my-reviews/{review}/runs/{run}/steps/{path}")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getMyRunStep", summary = "Read a step of a run for your work")
    public RunDetailDTO ownStep(
            WorkspaceContext ws, @PathVariable UUID review, @PathVariable UUID run, @PathVariable String path) {
        return history.step(reader(ws, review), run, path);
    }
}
