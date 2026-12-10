package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A person who joins a workspace by their own act through a team project join link, and who may do so. */
@Service
@RequiredArgsConstructor
public class MembershipByLink {
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private static final Set<IntegrationKind> ROSTER_KINDS = Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB);
    /** A connection that syncs now, or syncs again once its setup ends or it is resumed. */
    private static final Set<IntegrationState> SYNCING_STATES =
            Set.of(IntegrationState.PENDING, IntegrationState.ACTIVE, IntegrationState.SUSPENDED);

    private final ConnectionQueries connections;
    private final MembershipAudit audit;

    /**
     * Whether provider roster sync decides who is a member: an organization or group account with a GitHub or GitLab
     * connection that is not disconnected. Sync departs every member whom the roster lacks, whatever the role source.
     */
    @Transactional(readOnly = true)
    public boolean membersFollowProviderRoster(long workspaceId) {
        return workspaces
                        .findById(workspaceId)
                        .filter(workspace -> workspace.getAccountType() == AccountType.ORG)
                        .isPresent()
                && connections.findByWorkspaceId(workspaceId).stream()
                        .anyMatch(connection -> ROSTER_KINDS.contains(connection.kind())
                                && SYNCING_STATES.contains(connection.state()));
    }

    /**
     * The account, which has no current membership, joins the workspace by its own act through a team project join
     * link: a new membership, or an ended one that comes back, as {@code MEMBER} with a role that a person decided. It
     * is recorded as an admin's add is. The membership is share-locked until the caller's transaction ends.
     *
     * <p>The caller holds the workspace share-locked, which every other membership change locks for update, so no
     * removal, leave or sync runs beside it. Two joins of the same account make one membership. A former admin who
     * comes back as {@code MEMBER} narrows a role, so the database raises the workspace's authority generation: that
     * write waits for the other share holders of the workspace row, and two such joins at once can end in a deadlock
     * that the database breaks.
     *
     * @return whether this call made the membership; false when a join beside it made it first
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean join(long workspaceId, long accountId) {
        boolean joined = memberships.insertJoinedByLink(workspaceId, accountId) == 1
                || memberships.rejoinByLink(workspaceId, accountId) == 1;
        if (memberships.lockStandingMembership(workspaceId, accountId).isEmpty()) {
            throw new IllegalStateException("A membership made under the workspace lock is not current");
        }
        if (joined) {
            var member = memberships
                    .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                    .orElseThrow(() -> new EntityNotFoundException("Membership", accountId));
            audit.roleChanged(
                    ConfigAuditEntry.created(
                            ConfigAuditEntityType.WORKSPACE_ROLE,
                            accountId,
                            workspaceId,
                            MembershipService.snapshot(member)),
                    member,
                    null,
                    accountId);
        }
        return joined;
    }
}
