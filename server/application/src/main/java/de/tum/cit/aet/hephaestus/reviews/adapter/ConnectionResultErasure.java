package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stops the open reviews of the work that a connection brought when its access ends, and erases the practice results
 * derived from that work, and their feedback, with its data (ADR 0024). The stored origin identifies the work even after the mirror is gone. The erasure needs the workspace's
 * context fence ({@link DerivedResultEraser}).
 */
@Component
@ConditionalOnServerRole
@Order(1) // Before the Mentor: the reviews come before the conversation rows.
@RequiredArgsConstructor
public class ConnectionResultErasure implements ConnectionDataErasure {
    private final DerivedResultEraser eraser;
    private final EndedConnections endedConnections;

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
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        eraser.erase(ref.workspaceId(), ErasedWork.imports(ref));
        return ErasureProgress.DONE;
    }

    /**
     * Stops the reviews in the transaction that ends the access. The erasure is too late for that: it can follow days
     * later, or not at all. A connection that another one of the same tool replaces keeps its reviews, because the
     * workspace keeps the access.
     */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onAccessEnded(ConnectionLifecycleEvent.Deactivated event) {
        if (event.accessEnded()
                && covers(event.kind())
                && endedConnections.find(event).isPresent()) {
            var ref = new WorkspaceConnectionRef(event.kind(), event.workspaceId(), null, event.connectionId());
            eraser.stop(event.workspaceId(), ErasedWork.imports(ref));
        }
    }
}
