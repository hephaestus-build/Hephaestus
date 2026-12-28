package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelService;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelService.SharedAdminModelDTO;
import de.tum.cit.aet.hephaestus.aimodels.usage.AdminWorkspaceLlmUsageDTO;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageAdminService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageService;
import de.tum.cit.aet.hephaestus.aimodels.usage.WorkspaceLlmUsageReportDTO;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCatalog;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCatalog.AdminIntegrationHealthDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceAdminService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceAdminService.OwnerCandidateDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.AdminWorkspaceViewDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@ConditionalOnServerRole
@RestController
@RequestMapping("/admin/workspaces")
@RequireInstanceAdmin
@Tag(name = "Admin")
@RequiredArgsConstructor
class AdminWorkspaceDetailsController {
    private final WorkspaceAdminService workspaces;
    private final LlmUsageAdminService usage;
    private final LlmUsageService usageDetails;
    private final LlmModelService models;
    private final ConnectionCatalog connections;
    private final SyncStatusService syncStatus;
    private final Clock clock;

    @GetMapping("/{workspaceId}")
    @Operation(summary = "Read a workspace from instance administration", operationId = "adminGetWorkspaceDetails")
    public AdminWorkspaceDetailsDTO details(@PathVariable long workspaceId) {
        var workspace =
                workspaces.find(workspaceId).orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        var month = YearMonth.now(clock.withZone(ZoneOffset.UTC));
        var spend = usage.getWorkspaceUsage(workspaceId, month)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        return new AdminWorkspaceDetailsDTO(
                workspace,
                month.toString(),
                spend,
                models.sharedWithWorkspace(workspaceId),
                connections.adminHealth(List.of(workspaceId)).getOrDefault(workspaceId, List.of()),
                syncStatus.latestSuccessfulSyncs(List.of(workspaceId)).get(workspaceId));
    }

    @GetMapping("/{workspaceId}/owner-candidates")
    @Operation(summary = "Find candidates to appoint as owner", operationId = "adminListWorkspaceOwnerCandidates")
    public OffsetPageDTO<OwnerCandidateDTO> ownerCandidates(
            @PathVariable long workspaceId, @RequestParam(required = false) @Size(max = 200) @Nullable String q) {
        return workspaces.ownerCandidates(workspaceId, q);
    }

    @GetMapping("/{workspaceId}/usage")
    @Operation(summary = "Read a workspace's model usage totals by use and day", operationId = "adminGetWorkspaceUsage")
    public WorkspaceLlmUsageReportDTO usage(
            @PathVariable long workspaceId,
            @RequestParam(required = false) @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])") @Nullable String month) {
        var workspace =
                workspaces.find(workspaceId).orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        return usageDetails.getWorkspaceReport(
                workspace.id(), month == null ? YearMonth.now(clock.withZone(ZoneOffset.UTC)) : YearMonth.parse(month));
    }

    public record AdminWorkspaceDetailsDTO(
            @NonNull AdminWorkspaceViewDTO workspace,
            @NonNull String month,
            @NonNull AdminWorkspaceLlmUsageDTO usage,
            @NonNull List<SharedAdminModelDTO> sharedModels,
            @NonNull List<AdminIntegrationHealthDTO> integrations,
            @Nullable Instant lastSuccessfulSyncAt) {}
}
