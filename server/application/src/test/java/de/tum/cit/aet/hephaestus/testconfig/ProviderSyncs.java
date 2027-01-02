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

    /** Gives the workspace a connection whose people join. Tests of the connection lock use a real grant. */
    public static void designate(Workspace workspace) {
        if (WorkspaceTestFixtures.rolesConnection(workspace) == null)
            WorkspaceTestFixtures.designate(workspace, WorkspaceTestFixtures.retainedSource(workspace.getId()));
    }

    public static void sync(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            ProviderMembers memberships,
            Workspace workspace,
            Map<Long, ProviderMembers.Role> roles) {
        apply(transactions, locks, memberships, workspace, roles.keySet(), new ProviderMembers.Complete(roles));
    }

    public static void grant(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            ProviderMembers memberships,
            Workspace workspace,
            Long scmUserId,
            ProviderMembers.@Nullable Role role) {
        apply(
                transactions,
                locks,
                memberships,
                workspace,
                Set.of(scmUserId),
                new ProviderMembers.One(scmUserId, Optional.ofNullable(role)));
    }

    public static int ensure(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            ProviderMembers memberships,
            Workspace workspace,
            Set<Long> scmUserIds,
            Set<Long> listedUserIds) {
        return apply(
                transactions,
                locks,
                memberships,
                workspace,
                scmUserIds,
                new ProviderMembers.Incomplete(scmUserIds, listedUserIds));
    }

    /** A sync runs as a job of its workspace. */
    private static int apply(
            TransactionTemplate transactions,
            ProviderSyncLocks locks,
            ProviderMembers memberships,
            Workspace workspace,
            Set<Long> held,
            ProviderMembers.Update update) {
        return WorkFixtures.inWorkspace(
                workspace.getId(),
                () -> Objects.requireNonNull(transactions.execute(status -> memberships.apply(
                        hold(locks, workspace, held), WorkspaceTestFixtures.connectionOf(workspace), update))));
    }

    private static ProviderSync hold(ProviderSyncLocks locks, Workspace workspace, Set<Long> scmUserIds) {
        designate(workspace);
        return locks.lockUsers(workspace.getId(), scmUserIds)
                .orElseThrow(() -> new IllegalStateException("The workspace is gone"));
    }
}
