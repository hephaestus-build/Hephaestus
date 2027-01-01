package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What Hephaestus may do through one connection. A connection starts with nothing allowed, so an action that a later
 * release adds stays off until an admin allows it. Each send checks the stored choice again ({@link AllowedOperations}).
 *
 * <p>A direct message is not a choice of the workspace: the person who receives it allows it.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectionPermissions {
    private final WorkspaceLocks workspaces;
    private final MemberLocks members;
    private final ConnectionRepository rows;
    private final AuditLog audit;
    private final List<Integration<?, ?, ?, ?>> integrations;

    record Permission(long connectionId, List<Operation> allowed) implements ConfigAuditSnapshot {
        private Permission(long connectionId, Set<Operation> allowed) {
            this(connectionId, allowed.stream().sorted().toList());
        }
    }

    private Set<Operation> supported(Connection row) {
        var supported = EnumSet.noneOf(Operation.class);
        integrations.stream()
                .filter(provider -> provider.provider().equals(row.getKind().path()))
                .flatMap(provider -> provider.actions().stream())
                .map(Integration.Act::operation)
                .filter(operation -> operation != Operation.DIRECT_MESSAGE)
                .forEach(supported::add);
        return supported;
    }

    /** Each action that the tool of the connection declares, and whether it is allowed. */
    @Transactional(readOnly = true)
    public SortedMap<Operation, Boolean> list(long workspaceId, long id) {
        var row = rows.findByIdAndWorkspaceId(id, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
        var actions = new TreeMap<Operation, Boolean>();
        for (var operation : supported(row))
            actions.put(operation, row.getAllowedActions().contains(operation));
        return actions;
    }

    /**
     * Allows exactly these actions. None makes the connection read-only.
     *
     * @throws InvalidInputException if the tool of the connection does not declare one of them
     */
    @Transactional
    public void choose(long workspaceId, long id, long actor, Set<Operation> chosen) {
        if (workspaces.lockActive(workspaceId).isEmpty()) throw new EntityNotFoundException("Workspace", workspaceId);
        var row = rows.lockForSettings(workspaceId, id)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE)
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
        ConnectionAdminService.requireAdmin(members.holdAdmin(workspaceId, actor));
        if (!supported(row).containsAll(chosen))
            throw new InvalidInputException("This connection does not support one of these actions.");
        var before = row.getAllowedActions();
        if (before.equals(chosen)) return;
        row.allowActions(chosen);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_FEATURES,
                workspaceId,
                workspaceId,
                new Permission(id, before),
                new Permission(id, chosen)));
    }
}
