package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;

/** A provider sync's membership write, in one transaction behind the hold that a provider sync takes first. */
public final class ProviderSyncs {

    private ProviderSyncs() {}

    public static void sync(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            MembershipService memberships,
            Workspace workspace,
            Map<Long, Membership.WorkspaceRole> roles) {
        transactions.executeWithoutResult(
                status -> memberships.syncWorkspaceMembers(hold(locks, workspace, roles.keySet()), roles));
    }

    public static void grant(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            MembershipService memberships,
            Workspace workspace,
            Long scmUserId,
            Membership.@Nullable WorkspaceRole role) {
        transactions.executeWithoutResult(
                status -> memberships.applyProviderGrant(hold(locks, workspace, Set.of(scmUserId)), scmUserId, role));
    }

    public static int ensure(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            MembershipService memberships,
            Workspace workspace,
            Set<Long> scmUserIds,
            Set<Long> listedUserIds) {
        return Objects.requireNonNull(transactions.execute(status ->
                memberships.ensureMemberships(hold(locks, workspace, scmUserIds), scmUserIds, listedUserIds)));
    }

    private static ProviderSync hold(ProviderSyncLocks locks, Workspace workspace, Set<Long> scmUserIds) {
        return locks.lockUsers(workspace.getId(), scmUserIds)
                .orElseThrow(() -> new IllegalStateException("The workspace is gone"));
    }
}
