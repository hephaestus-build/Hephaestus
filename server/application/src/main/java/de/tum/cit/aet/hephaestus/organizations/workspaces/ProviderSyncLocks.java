package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one way into a provider sync's membership writes, and the one statement of the order in which people and
 * workspaces are locked:
 *
 * <ol>
 *   <li>Fences come before every row. A writer waits for the copy fence ({@code PersonDataCopyFence}) first, and a
 *       writer of several people then holds all their person-data keys: native, then ownership keys. An erasure
 *       admission holds the copy fence and the person's keys exclusive and then locks the person's and the
 *       administrator's account rows, so a row held while waiting for a fence can close a cycle with it (#6190,
 *       #6803). A writer of one account, such as a board capture, takes that account's write fence after the workspace
 *       row. That fence holds the account's native keys shared and no ownership key. The only holder of an
 *       exclusive native key is an erasure admission, which locks no workspace row. A sign-in
 *       or connect holds the ownership key of its identity exclusive before any account or workspace row, and a claim
 *       in it then locks workspace rows. No writer takes an ownership key after a workspace row that others see.
 *       A GitHub commit write ({@code ErasedCommitActors.holdNoneErased}) knows the commit's people only once the
 *       commit is stored. It holds their native keys shared after the workspace and connection rows, and no
 *       ownership key. The erasure admission locks no connection row either. A Mentoring Plan write holds the
 *       native keys of the people it adds shared after the workspace row and before the first account row.
 *       It holds no ownership key.
 *   <li>Workspace rows come before account rows, each in id order. A provider sync, a board capture and its
 *       deletion, a board feedback run, a personal mentor attempt's prepare, dispatch, renewal and commit,
 *       the claim of an unclaimed account and each erasure step
 *       ({@code HoldsWorkspaceRows}, or else {@code AdministratorWorkspaceHold}) take them so. An erasure step holds
 *       the person's and the administrator's account rows only after its workspaces (#6803). The personal space step
 *       is the one exception: it locks the person's personal workspace after the accounts. Its {@code prepareErasure}
 *       suspended that workspace first, so a writer that shares it then finds it inactive and locks no account row
 *       after it.
 *   <li>Connections and the rows below them come after, as {@code docs/contributor/transactions.mdx} lists them. A
 *       connection activation registers a namespace, which waits for the copy fence. So an admin connect or
 *       reconnect, an OAuth completion and a GitHub installation wait for that fence before their first row
 *       ({@code SourceProviderNamespaces.holdBeforeConnection}). Creation of a workspace with a token also takes
 *       the fence before its first row.
 * </ol>
 *
 * <p>Call it before anything else in the transaction locks an account or a workspace row; a member event handler calls
 * it before its route lock. The sync locks the account rows of the people that it names, except those that an erasure
 * is deleting: the erasure's steps hold them. It reads that status under the people's keys, which every erasure
 * admission takes exclusive before it marks the account. The sync then writes no human that it did not name here: one
 * listed after this read keeps their grant until the next sync. A departure of a member that it did not name
 * share-locks their account row with {@code SKIP LOCKED}, never waiting, and keeps that lock until commit.
 */
@Service
@RequiredArgsConstructor
public class ProviderSyncLocks {

    private final WorkspaceRepository workspaces;
    private final ConnectionPeople connections;
    private final WorkspaceRoots.Organizations links;
    private final EntityManager entityManager;
    private final GitProviderRegistry providers;
    // PeopleRegistryService exists in the server role only. A sync reads it only to name someone or end a membership.
    private final ObjectProvider<PeopleRegistry> people;

    /** The hold, or empty when the workspace no longer exists. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ProviderSync> lock(long workspaceId, Collection<PersonIdentity> identities) {
        return hold(workspaceId, identities);
    }

    /** As {@link #lock}, for the human provider users among {@code scmUserIds}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ProviderSync> lockUsers(long workspaceId, Collection<Long> scmUserIds) {
        return hold(
                workspaceId,
                providers.actors(scmUserIds).values().stream()
                        .filter(GitProviderRegistry.ActorProfile::human)
                        .map(actor -> new PersonIdentity(actor.serverId(), actor.providerUserKey(), null))
                        .toList());
    }

    private Optional<ProviderSync> hold(long workspaceId, Collection<PersonIdentity> identities) {
        var held = Set.copyOf(identities);
        if (!held.isEmpty()) people.getObject().holdBeforeEnsuring(held);
        return workspaces.findByIdForUpdate(workspaceId).map(workspace -> {
            // The locking query returns a workspace that this transaction loaded before with its earlier values.
            entityManager.refresh(workspace);
            return new ProviderSync(
                    workspace,
                    connections.choice(workspaceId),
                    links.organizationOf(workspace).orElse(null),
                    held,
                    held.isEmpty()
                            ? new PeopleRegistry.HeldAccounts(Set.of(), Set.of())
                            : people.getObject().holdAccounts(held),
                    accountId -> people.getObject().tryHoldUnerased(accountId),
                    connectionId -> !connections
                            .listed(workspaceId, connectionId)
                            .here()
                            .isEmpty());
        });
    }
}
