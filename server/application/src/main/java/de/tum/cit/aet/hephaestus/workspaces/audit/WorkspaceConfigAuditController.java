package de.tum.cit.aet.hephaestus.workspaces.audit;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntryViewDTO;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditFilterParams;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditQuery;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TotalCountDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Workspace-admin history of admin configuration changes. Lives in {@code workspace} rather than
 * beside its instance-admin twin because it needs {@code WorkspaceContext}, and {@code core} must not
 * depend on {@code workspace}; it reaches the trail through the {@code auditlog} port.
 *
 * <p>{@code entityType} + {@code entityId} + {@code changedKey} are the per-resource and per-control
 * history contract that the settings pages filter on.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/config-audit")
@Tag(name = "Config Audit", description = "Workspace-scoped history of admin configuration changes")
@RequiredArgsConstructor
public class WorkspaceConfigAuditController {

    private final ConfigAuditQuery configAuditQuery;

    @GetMapping
    @Operation(
            summary = "List this workspace's admin configuration changes (newest first)",
            operationId = "listWorkspaceConfigAuditEvents")
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<CursorPageDTO<ConfigAuditEntryViewDTO>> list(
            WorkspaceContext workspaceContext,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @ParameterObject ConfigAuditFilterParams filter) {
        // The workspace comes from the resolved context, never from a request param — it is the
        // tenancy boundary, so a caller must not be able to widen it.
        return ResponseEntity.ok(
                configAuditQuery.listForWorkspace(workspaceContext.id(), filter.toFilter(), cursor, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read a workspace configuration change", operationId = "getWorkspaceConfigAuditEvent")
    @RequireAtLeastWorkspaceAdmin
    public ResponseEntity<ConfigAuditEntryViewDTO> get(WorkspaceContext workspaceContext, @PathVariable Long id) {
        return ResponseEntity.of(configAuditQuery.getForWorkspace(workspaceContext.id(), id));
    }

    @GetMapping("/count")
    @Operation(
            summary = "Count this workspace's configuration changes a filter matches",
            operationId = "countWorkspaceConfigAuditEvents")
    @RequireAtLeastWorkspaceAdmin
    public TotalCountDTO count(WorkspaceContext workspaceContext, @ParameterObject ConfigAuditFilterParams filter) {
        return new TotalCountDTO(configAuditQuery.countForWorkspace(workspaceContext.id(), filter.toFilter()));
    }
}
