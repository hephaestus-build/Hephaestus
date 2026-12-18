package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one way into a provider sync's membership writes. It holds the person-data keys of every person that the sync
 * may write, then the workspace, and then their account rows in id order. An administrator's erasure of a person
 * holds the person's key and then locks both their account rows, so the sync takes no row before the keys (#6190).
 * A team join, a submission and a team mentor run lock the workspace and then an account row, so the sync takes the
 * accounts after the workspace. Call it before anything else in the transaction locks an account or a workspace row.
 * The sync then writes no human that it did not name here: one listed after this read keeps their grant until the
 * next sync. A departure of a member that it did not name takes their account row without waiting.
 */
@Service
@RequiredArgsConstructor
public class ProviderSyncLocks {

    private final WorkspaceRepository workspaces;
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
                scmUserIds.stream()
                        .flatMap(scmUserId -> providers.actor(scmUserId).stream())
                        .filter(GitProviderRegistry.ActorProfile::human)
                        .map(actor -> new PersonIdentity(actor.providerId(), actor.providerUserKey(), null))
                        .toList());
    }

    private Optional<ProviderSync> hold(long workspaceId, Collection<PersonIdentity> identities) {
        var held = Set.copyOf(identities);
        if (!held.isEmpty()) people.getObject().holdBeforeEnsuring(held);
        return workspaces
                .findByIdForUpdate(workspaceId)
                .map(workspace -> new ProviderSync(
                        workspace,
                        held,
                        held.isEmpty()
                                ? new PeopleRegistry.HeldAccounts(Set.of(), Set.of())
                                : people.getObject().holdAccounts(held),
                        accountId -> people.getObject().tryHoldUnerased(accountId)));
    }
}
