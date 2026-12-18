package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import java.util.Set;

/**
 * A provider sync's hold on the people that it may write and on their workspace. Only {@link ProviderSyncLocks} makes
 * one, and every membership write of a provider sync in {@link MembershipService} takes one, so a sync cannot lock
 * the workspace before its people.
 */
public final class ProviderSync {

    private final Workspace workspace;
    private final Set<PersonIdentity> people;

    ProviderSync(Workspace workspace, Set<PersonIdentity> people) {
        this.workspace = workspace;
        this.people = people;
    }

    /** The workspace, locked. */
    public Workspace workspace() {
        return workspace;
    }

    boolean holds(GitProviderRegistry.ActorProfile actor) {
        return people.contains(new PersonIdentity(actor.providerId(), actor.providerUserKey(), null));
    }
}
