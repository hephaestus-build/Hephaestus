package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.operator.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.audit.WorkspaceAuditSnapshots.SupportResourcesSnapshot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.SupportResourcesDTO;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WorkspaceSupportResourcesService {
    private final WorkspaceRepository workspaces;
    private final OperatorStatementQuery operator;
    private final AuditLog configAudit;

    @Transactional(readOnly = true)
    public SupportResourcesDTO effective(long workspaceId) {
        var own = workspaces.findSupportResources(workspaceId);
        if (own.isPresent()) {
            return new SupportResourcesDTO(own.get(), SupportResourcesDTO.Source.WORKSPACE);
        }
        return instance();
    }

    /**
     * Sets the workspace's own text, or clears it for a blank one. The audit row holds whether a text is set and its
     * digest, never the text: an admin's words may name people, and the audit trail is append-only.
     */
    @Transactional
    public SupportResourcesDTO update(long workspaceId, @Nullable String text) {
        String own = text == null || text.isBlank() ? null : text.strip();
        // The lock holds off a status change, so a suspended or purged workspace keeps no new text.
        Workspace workspace = workspaces
                .findByIdForUpdate(workspaceId)
                .filter(found -> found.getStatus() == Workspace.WorkspaceStatus.ACTIVE)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", Long.toString(workspaceId)));
        var before = SupportResourcesSnapshot.of(workspace.getSupportResources());
        workspace.setSupportResources(own);
        workspaces.save(workspace);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_SUPPORT_RESOURCES,
                workspaceId,
                workspaceId,
                before,
                SupportResourcesSnapshot.of(own)));
        return own != null ? new SupportResourcesDTO(own, SupportResourcesDTO.Source.WORKSPACE) : instance();
    }

    private SupportResourcesDTO instance() {
        String instance = operator.operatorStatement().supportResources();
        return new SupportResourcesDTO(instance, instance == null ? null : SupportResourcesDTO.Source.INSTANCE);
    }
}
