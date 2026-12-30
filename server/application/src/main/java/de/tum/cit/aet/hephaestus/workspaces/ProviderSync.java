package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.util.Objects;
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

    ProviderSync(
            Workspace workspace,
            @Nullable Long organizationId,
            Set<PersonIdentity> people,
            PeopleRegistry.HeldAccounts accounts,
            LongPredicate tryHoldUnerased) {
        this.workspace = workspace;
        this.organizationId = organizationId;
        this.people = people;
        this.accounts = accounts;
        this.tryHoldUnerased = tryHoldUnerased;
    }

    public long workspaceId() {
        return workspace.getId();
    }

    public @Nullable Long organizationId() {
        return organizationId;
    }

    /** Check after the sync has refreshed and locked the workspace. */
    public boolean follows(long connectionId) {
        return Objects.equals(workspace.getMembershipConnectionId(), connectionId);
    }

    public boolean hasSyncedMembers() {
        return workspace.getMembersSyncedAt() != null;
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
        return people.contains(new PersonIdentity(actor.providerId(), actor.providerUserKey(), null));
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
