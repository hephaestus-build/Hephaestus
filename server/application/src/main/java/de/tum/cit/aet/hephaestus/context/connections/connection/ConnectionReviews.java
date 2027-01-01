package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceReviews;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectionReviews {
    private static final Set<Operation> COMMENTS = Set.of(
            Operation.COMMENT, Operation.REPLY, Operation.REACT, Operation.EDIT, Operation.RESOLVE, Operation.REOPEN);
    private final WorkspaceLocks workspaces;
    private final MemberLocks members;
    private final ConnectionRepository rows;
    private final AuditLog audit;
    private final WorkspaceReviews settings;
    private final List<Integration<?, ?, ?, ?>> integrations;

    private Set<Operation> comments(Connection row) {
        var supported = EnumSet.noneOf(Operation.class);
        integrations.stream()
                .filter(provider -> provider.provider().equals(row.getKind().path()))
                .flatMap(provider -> provider.actions().stream())
                .map(Integration.Act::operation)
                .filter(COMMENTS::contains)
                .forEach(supported::add);
        return supported;
    }

    private static boolean enabled(Connection row, Set<Operation> comments) {
        return !comments.isEmpty() && row.getAllowedActions().containsAll(comments);
    }

    record Permission(long connectionId, boolean enabled) implements ConfigAuditSnapshot {}

    @Transactional(readOnly = true)
    public boolean enabled(long workspaceId, long id) {
        return rows.findByIdAndWorkspaceId(id, workspaceId)
                .map(row -> enabled(row, comments(row)))
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
    }

    @Transactional
    public void choose(long workspaceId, long id, long actor, boolean enabled) {
        if (workspaces.lockActive(workspaceId).isEmpty()) throw new EntityNotFoundException("Workspace", workspaceId);
        var row = rows.lockForSettings(workspaceId, id)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE)
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
        ConnectionAdminService.requireAdmin(members.holdAdmin(workspaceId, actor));
        var comments = comments(row);
        if (enabled && comments.isEmpty())
            throw new AccessForbiddenException("This connection does not support comments.");
        settings.enableReviews(workspaceId);
        var allowed = EnumSet.noneOf(Operation.class);
        allowed.addAll(row.getAllowedActions());
        boolean before = enabled(row, comments);
        if (enabled) allowed.addAll(comments);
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
