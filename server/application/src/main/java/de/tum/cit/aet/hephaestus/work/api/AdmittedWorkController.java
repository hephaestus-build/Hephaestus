package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityPeopleRangeParams;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.SourceActivityDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work")
@RequiredArgsConstructor
public class AdmittedWorkController {
    private final AdmittedWorkService work;
    private final SourceActivityService activity;

    public record Selection(
            @Nullable String source, @Nullable String team) {}

    @GetMapping("/activity")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "getSourceActivity", summary = "List work by its latest activity in the selected range")
    public CursorPageDTO<SourceActivityDTO> getSourceActivity(
            WorkspaceContext workspace,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(defaultValue = "false") boolean own,
            @ParameterObject Selection selection,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        return activity.page(
                workspace.id(),
                PersonAct.fromPrincipal(),
                new SourceActivityService.Filters(range, own, selection.source(), selection.team()),
                cursor,
                size);
    }

    @GetMapping("/activity/summary")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getSourceActivitySummary",
            summary = "Count activity outside code repositories by source, action and UTC day")
    public SourceActivitySummaryDTO getSourceActivitySummary(
            WorkspaceContext workspace,
            @ParameterObject ActivityPeopleRangeParams range,
            @RequestParam(defaultValue = "false") boolean own,
            @ParameterObject Selection selection) {
        return activity.summary(
                workspace.id(),
                PersonAct.fromPrincipal(),
                new SourceActivityService.Filters(range, own, selection.source(), selection.team()));
    }

    @GetMapping("/sources")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "getWorkSources", summary = "List additional sources you can read in this workspace")
    public List<ProviderReference> getWorkSources(WorkspaceContext workspace) {
        return activity.sources(workspace.id(), PersonAct.fromPrincipal());
    }

    @GetMapping("/items")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "listWorkItems", summary = "List work you can read, newest additions first")
    public CursorPageDTO<AdmittedWorkItemDTO> listWorkItems(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        return work.list(workspace.id(), PersonAct.fromPrincipal(), cursor, size);
    }

    @GetMapping("/items/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "getWorkItem", summary = "Read one item and its related work")
    public AdmittedWorkDetailDTO getWorkItem(WorkspaceContext workspace, @PathVariable String itemId) {
        return work.detail(workspace.id(), PersonAct.fromPrincipal(), itemId);
    }
}
