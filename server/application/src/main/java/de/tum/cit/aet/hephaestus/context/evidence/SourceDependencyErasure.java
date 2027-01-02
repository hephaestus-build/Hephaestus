package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** An import can lose its words while its item remains in the index. Retire the copies before erasing the source. */
@Component
@ConditionalOnServerRole
@Order(3)
@RequiredArgsConstructor
class SourceDependencyErasure implements ItemErasure, ConnectionDataErasure {
    private final ApplicationEventPublisher events;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseDocuments(WorkspaceConnectionRef source, Collection<Long> itemIds, Reason reason) {
        eraseItems(source.workspaceId(), itemIds);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(long workspaceId, ItemKind kind, Collection<Long> itemIds, Reason reason) {
        if (kind.isDocument()) throw new IllegalArgumentException("Documents require an importing connection");
        eraseItems(workspaceId, itemIds);
    }

    private void eraseItems(long workspaceId, Collection<Long> ids) {
        for (long id : new TreeSet<>(ids))
            events.publishEvent(new SourceErased(workspaceId, SourceDependencies.item(workspaceId, id)));
    }

    @Override
    public boolean covers(IntegrationKind kind) {
        return true;
    }

    @Override
    public Rows rows() {
        return Rows.DERIVED;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of();
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        var key = SourceDependencies.connection(
                ref.workspaceId(), ref.connectionId(), ref.kind().name());
        events.publishEvent(new SourceErased(ref.workspaceId(), key));
        return ErasureProgress.DONE;
    }
}
