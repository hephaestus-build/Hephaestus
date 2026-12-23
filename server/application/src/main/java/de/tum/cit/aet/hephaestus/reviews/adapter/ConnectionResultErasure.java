package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases the practice results derived from the work that a connection brought, and their feedback, when the connection
 * ends (ADR 0024). It also cancels the open reviews of that work. The kind of the reviewed item names the family of its
 * provider, so the results go also when their mirrored source is already gone. {@link DerivedResultEraser} refuses to
 * run without the workspace's context fence.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionResultErasure implements ConnectionDataErasure {
    private final DerivedResultEraser eraser;

    @Override
    public boolean covers(IntegrationKind kind) {
        return kind.family() != IntegrationFamily.SUBMISSION;
    }

    @Override
    public Rows rows() {
        return Rows.DERIVED;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.PRACTICE_RESULTS, Erased.FEEDBACK, Erased.ANSWERS);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of(Kept.REVIEW_RECORDS, Kept.OTHER_RESULTS);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(WorkspaceConnectionRef ref) {
        eraser.erase(ref.workspaceId(), reviewedWork(ref));
    }

    private static ErasedWork reviewedWork(WorkspaceConnectionRef ref) {
        return switch (ref.family()) {
            case SCM -> ErasedWork.CODE;
            case DOCUMENTATION -> ErasedWork.DOCUMENTS;
            case MESSAGING -> ErasedWork.THREADS;
            case SUBMISSION ->
                throw new IllegalArgumentException("No result derives from a " + ref.kind() + " connection");
        };
    }
}
