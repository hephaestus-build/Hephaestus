package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;

/** A provider sync's membership write, in one transaction behind the hold that a provider sync takes first. */
public final class ProviderSyncs {

    private ProviderSyncs() {}

    /** Workspaces checks only the designated ID. Tests of the connection lock use a real grant. */
    public static void designate(Workspace workspace) {
        if (workspace.getMembershipConnectionId() != null) return;
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE workspace SET membership_connection_id = 1, member_connection_ids = '{1}' WHERE id = ? AND membership_connection_id IS NULL",
                        workspace.getId());
        workspace.setMembershipConnectionId(1L);
        workspace.letMembersJoinFrom(1L, true);
    }

    public static void sync(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            ProviderMembers memberships,
            Workspace workspace,
            Map<Long, ProviderMembers.Role> roles) {
        transactions.executeWithoutResult(status -> memberships.apply(
                hold(locks, workspace, roles.keySet()),
                Objects.requireNonNull(workspace.getMembershipConnectionId()),
                new ProviderMembers.Complete(roles)));
    }

    public static void grant(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            ProviderMembers memberships,
            Workspace workspace,
            Long scmUserId,
            ProviderMembers.@Nullable Role role) {
        transactions.executeWithoutResult(status -> memberships.apply(
                hold(locks, workspace, Set.of(scmUserId)),
                Objects.requireNonNull(workspace.getMembershipConnectionId()),
                new ProviderMembers.One(scmUserId, Optional.ofNullable(role))));
    }

    public static int ensure(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            ProviderMembers memberships,
            Workspace workspace,
            Set<Long> scmUserIds,
            Set<Long> listedUserIds) {
        return Objects.requireNonNull(transactions.execute(status -> memberships.apply(
                hold(locks, workspace, scmUserIds),
                Objects.requireNonNull(workspace.getMembershipConnectionId()),
                new ProviderMembers.Incomplete(scmUserIds, listedUserIds))));
    }

    private static ProviderSync hold(ProviderSyncLocks locks, Workspace workspace, Set<Long> scmUserIds) {
        designate(workspace);
        return locks.lockUsers(workspace.getId(), scmUserIds)
                .orElseThrow(() -> new IllegalStateException("The workspace is gone"));
    }
}
