package de.tum.cit.aet.hephaestus.work.scm.github.organization;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The hold of a member event that stores what GitHub reported. The membership listener then changes the members of the
 * workspace in the same transaction, so {@link SourceWrites#write}, which shares the workspace, cannot serve it.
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
                        .filter(sync -> sync.workspace().getStatus() == WorkspaceStatus.ACTIVE)
                        .isPresent()
                && locks.hold(grant.workspaceId(), grant.connection()).isPresent();
    }
}
