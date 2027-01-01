package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceReviews;
import java.util.EnumSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectionReviews {
    private static final Set<Operation> COMMENTS =
            Set.of(Operation.COMMENT, Operation.REPLY, Operation.REACT, Operation.EDIT);
    private final WorkspaceLocks workspaces;
    private final MemberLocks members;
    private final ConnectionRepository rows;
    private final AuditLog audit;
    private final WorkspaceReviews settings;

    record Permission(long connectionId, boolean enabled) implements ConfigAuditSnapshot {}

    @Transactional(readOnly = true)
    public boolean enabled(long workspaceId, long id) {
        return rows.findByIdAndWorkspaceId(id, workspaceId)
                .map(row -> row.getAllowedActions().containsAll(COMMENTS))
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
    }

    @Transactional
    public void choose(long workspaceId, long id, long actor, boolean enabled) {
        if (workspaces.lockActive(workspaceId).isEmpty()) throw new EntityNotFoundException("Workspace", workspaceId);
        var row = rows.lockForSettings(workspaceId, id)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE)
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
        ConnectionAdminService.requireAdmin(members.holdAdmin(workspaceId, actor));
        settings.enableReviews(workspaceId);
        var allowed = EnumSet.noneOf(Operation.class);
        allowed.addAll(row.getAllowedActions());
        boolean before = allowed.containsAll(COMMENTS);
        if (enabled) allowed.addAll(COMMENTS);
        else allowed.removeAll(COMMENTS);
        if (allowed.equals(row.getAllowedActions())) return;
        row.allowActions(allowed);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_FEATURES,
                workspaceId,
                workspaceId,
                new Permission(id, before),
                new Permission(id, enabled)));
    }
}
