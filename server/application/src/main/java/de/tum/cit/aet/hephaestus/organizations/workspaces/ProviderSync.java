package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.Set;
import java.util.function.LongPredicate;
import org.jspecify.annotations.Nullable;

/**
 * A provider sync's hold on the people that it may write, on their accounts and on their workspace. Only
 * {@link ProviderSyncLocks} makes one, and every membership write of a provider sync in {@link ProviderMembers}
 * takes one, so a sync cannot lock the workspace before its people's keys.
 */
public final class ProviderSync {

    private final Workspace workspace;
    private final @Nullable Long organizationId;
    private final Set<PersonIdentity> people;
    private final PeopleRegistry.HeldAccounts accounts;
    private final LongPredicate tryHoldUnerased;
    private final ConnectionPeople.Choice connections;
    private final LongPredicate listsMembers;

    ProviderSync(
            Workspace workspace,
            ConnectionPeople.Choice connections,
            @Nullable Long organizationId,
            Set<PersonIdentity> people,
            PeopleRegistry.HeldAccounts accounts,
            LongPredicate tryHoldUnerased,
            LongPredicate listsMembers) {
        this.workspace = workspace;
        this.connections = connections;
        this.organizationId = organizationId;
        this.people = people;
        this.accounts = accounts;
        this.tryHoldUnerased = tryHoldUnerased;
        this.listsMembers = listsMembers;
    }

    public long workspaceId() {
        return workspace.getId();
    }

    public @Nullable Long organizationId() {
        return organizationId;
    }

    /** Whether people from this connection can join. */
    public boolean admits(long connectionId) {
        return connections.letsJoin(connectionId);
    }

    /** Whether this connection also decides who is an ADMIN. Every other one makes only a MEMBER. */
    public boolean setsRoles(long connectionId) {
        return connections.setsRoles(connectionId);
    }

    /** Whether an earlier sync of this connection read its member list, so what is stored of it is a whole list. */
    public boolean hasReadMembersOf(long connectionId) {
        return setsRoles(connectionId)
                ? organizationId != null && workspace.getMembersSyncedAt() != null
                : listsMembers.test(connectionId);
    }

    /** The workspace, locked. */
    Workspace workspace() {
        return workspace;
    }

    /** Whether the locked workspace takes writes now. The lock itself does not look at the status. */
    public boolean active() {
        return workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE;
    }

    boolean holds(GitProviderRegistry.ActorProfile actor) {
        return people.contains(new PersonIdentity(actor.serverId(), actor.providerUserKey(), null));
    }

    /**
     * Whether the sync may end this account's membership: no erasure is deleting the account, and the sync holds the
     * account row or takes it now without waiting. That erasure removes the membership itself, and a departure written now
     * would outlive it (#6797). A row that another transaction holds is left to the next sync.
     */
    boolean mayDepart(long accountId) {
        if (accounts.erasing().contains(accountId)) return false;
        return accounts.held().contains(accountId) || tryHoldUnerased.test(accountId);
    }
}
