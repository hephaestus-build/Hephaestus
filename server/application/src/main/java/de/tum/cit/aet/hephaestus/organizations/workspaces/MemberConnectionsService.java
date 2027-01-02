package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.audit.WorkspaceAuditSnapshots.MemberConnectionSnapshot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.exception.InsufficientWorkspacePermissionsException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class MemberConnectionsService implements MemberConnections {
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final ConnectionPeople connections;
    private final ProviderMembershipService providerMemberships;
    private final EntityManager entityManager;
    private final AuditLog audit;
    // The server role has both. Another role only reads, or ends a connection that lets nobody join.
    private final ObjectProvider<PeopleRegistry> people;
    private final ObjectProvider<MemberLocks> admins;

    @Override
    @Transactional(readOnly = true)
    public Set<Long> of(long workspaceId) {
        return connections.choice(workspaceId).joining();
    }

    @Override
    @Transactional(readOnly = true)
    public Setting read(long workspaceId, long connectionId) {
        var choice = connections.choice(workspaceId);
        var listed = connections.listed(workspaceId, connectionId);
        return new Setting(
                choice.letsJoin(connectionId),
                Objects.equals(choice.roles(), connectionId),
                memberships.countHeldByConnections(
                        workspaceId,
                        listed.here().stream()
                                .filter(account -> !listed.elsewhere().contains(account))
                                .toArray(Long[]::new)));
    }

    @Override
    @Transactional(readOnly = true)
    public Preview preview(long workspaceId, Collection<PersonIdentity> listed) {
        var people = listed.stream()
                .filter(person -> person.teamId() == null)
                .distinct()
                .toList();
        var counted = memberships.countJoining(
                workspaceId,
                people.stream().map(PersonIdentity::serverId).toArray(Long[]::new),
                people.stream().map(PersonIdentity::subject).toArray(String[]::new));
        return new Preview(counted.getListed(), counted.getJoining());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean change(long workspaceId, long connectionId, boolean enabled, long adminAccountId) {
        var workspace = lock(workspaceId);
        // The role counts as it is now: a change of a role takes the same workspace lock.
        if (!admins.getObject().holdAdmin(workspaceId, adminAccountId))
            throw new InsufficientWorkspacePermissionsException(
                    workspace.getWorkspaceSlug(), "Only a workspace admin can choose whose people can join.");
        boolean before = connections.choice(workspaceId).letsJoin(connectionId);
        if (before != enabled) {
            if (!enabled) end(workspaceId, connectionId);
            connections.letJoin(workspaceId, connectionId, enabled);
        }
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.MEMBER_CONNECTION,
                connectionId,
                workspaceId,
                new MemberConnectionSnapshot(before),
                new MemberConnectionSnapshot(enabled)));
        return before != enabled;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(long workspaceId, long connectionId) {
        lock(workspaceId);
        end(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void replace(long workspaceId, long connectionId, long by) {
        lock(workspaceId);
        connections.replace(workspaceId, connectionId, by);
    }

    private Workspace lock(long workspaceId) {
        var workspace = workspaces
                .findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        // The locking query returns a workspace that this transaction loaded before with its earlier values.
        entityManager.refresh(workspace);
        return workspace;
    }

    private void end(long workspaceId, long connectionId) {
        boolean setsRoles = Objects.equals(connections.choice(workspaceId).roles(), connectionId);
        var listed = connections.listed(workspaceId, connectionId);
        var gone = new ArrayList<Long>();
        for (var member : memberships.findByWorkspace_Id(workspaceId)) {
            Long accountId = member.getAccountId();
            if (listed.here().contains(accountId)
                    && providerMemberships.drop(member, listed, setsRoles, this::holdUnlessErasing))
                gone.add(accountId);
        }
        connections.unlist(workspaceId, connectionId, gone);
    }

    /** An erasure removes the membership itself. Any other holder of the row makes the whole change wait. */
    private boolean holdUnlessErasing(long accountId) {
        var registry = people.getObject();
        if (registry.tryHoldUnerased(accountId)) return true;
        if (registry.isErasing(accountId)) return false;
        throw new CannotAcquireLockException("Another request changes an account that would lose its membership");
    }
}
