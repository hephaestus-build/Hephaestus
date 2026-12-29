package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@ConditionalOnServerRole
@RestController
@RequestMapping("/admin")
@RequireInstanceAdmin
@Tag(name = "Admin")
@RequiredArgsConstructor
class InstanceOverviewController {
    private final InstanceOverviewService overview;
    private final ServerActivityService activity;
    private final ServerOperationsService operations;

    @GetMapping("/overview")
    @Operation(summary = "Read the server overview", operationId = "adminGetInstanceOverview")
    public InstanceOverviewDTO get() {
        return overview.overview();
    }

    @GetMapping("/overview/activity")
    @Operation(summary = "Read server activity and review queue aggregates", operationId = "adminGetServerActivity")
    public ServerActivityDTO activity() {
        return activity.read();
    }

    @GetMapping("/overview/operations")
    @Operation(
            summary = "Compare review flow and service delays across team workspaces",
            operationId = "adminGetServerOperations")
    public ServerOperationsDTO operations() {
        return operations.read(SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/workspaces/health")
    @Operation(
            summary = "Find workspaces with a refused integration or an unchosen budget",
            operationId = "adminGetWorkspaceHealth")
    public InstanceOverviewDTO.AdminWorkspaceHealthDTO health() {
        return overview.workspaceHealth();
    }

    @GetMapping("/research-disclosures/availability")
    @Operation(
            summary = "Check whether the server runs research or has an open dataset",
            operationId = "adminHasResearch")
    public boolean research() {
        return overview.hasResearch();
    }
}
