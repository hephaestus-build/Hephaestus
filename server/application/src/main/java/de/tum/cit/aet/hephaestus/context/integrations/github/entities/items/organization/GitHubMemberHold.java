package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A member event stores what GitHub reported and updates workspace membership in the same transaction.
 * It needs the workspace row for update, so the shared lock of {@link SourceWrites#write} does not suffice.
 */
@Component
@RequiredArgsConstructor
class GitHubMemberHold {
    private final SourceWrites sourceWrites;
    private final ProviderSyncLocks syncLocks;
    private final ConnectionLocks locks;

    /** The connection to read the membership with. Empty when the workspace cannot read GitHub. */
    Optional<SourceGrant> find(long workspaceId) {
        return sourceWrites.find(workspaceId, IntegrationKind.GITHUB);
    }

    /**
     * Holds the person, the workspace and the connection alone until the transaction ends, in the order of
     * {@link ProviderSyncLocks}. False when the grant ended or the workspace is suspended.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(SourceGrant grant, PersonIdentity person) {
        return syncLocks
                        .lock(grant.workspaceId(), List.of(person))
                        // Neither lock looks at the status, and a suspended workspace keeps its grant.
                        .filter(ProviderSync::active)
                        .isPresent()
                && locks.hold(grant.workspaceId(), grant.connection()).isPresent();
    }
}
