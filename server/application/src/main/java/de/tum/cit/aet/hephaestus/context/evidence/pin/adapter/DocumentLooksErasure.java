package de.tum.cit.aet.hephaestus.context.evidence.pin.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Says which documents are gone, so that each session ends the answers and notes that rest on them. What rests only on
 * other work stays, and a document that only became too old ends nothing.
 */
@Component
@ConditionalOnServerRole
@Order(2) // After Reviews, which says which results are gone that rest on the documents.
@RequiredArgsConstructor
class DocumentLooksErasure implements ItemErasure, ConnectionDataErasure {
    /** A look that began before the erasure committed ends in this time. */
    private static final Duration OPEN_LOOKS = Duration.ofMinutes(5);

    private final ItemIndexService items;
    private final ItemRepository stored;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseDocuments(WorkspaceConnectionRef source, Collection<Long> itemIds, Reason reason) {
        if (reason == Reason.TOO_OLD) return;
        erased(source.workspaceId(), List.copyOf(itemIds));
    }

    /** The integration of a conversation tool says itself which of its threads are gone. */
    @Override
    public void erase(long workspaceId, ItemKind kind, Collection<Long> itemIds, Reason reason) {}

    @Override
    public boolean covers(IntegrationKind kind) {
        return kind.family() == IntegrationFamily.DOCUMENTATION;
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
        erased(ref.workspaceId(), items.imports(ref));
        return ErasureProgress.DONE;
    }

    /** A document that a later connection brought is another item, so its answers stay. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void repeatOutside(WorkspaceConnectionRef ref, Instant erasedAt) {
        List<Long> gone = items.imports(ref);
        if (gone.isEmpty()) return;
        var since = firstStored(ref.workspaceId(), gone);
        if (since.isBefore(erasedAt)) publish(ref.workspaceId(), gone, since, erasedAt.plus(OPEN_LOOKS));
    }

    private void erased(long workspaceId, List<Long> gone) {
        if (!gone.isEmpty()) publish(workspaceId, gone, firstStored(workspaceId, gone), null);
    }

    private Instant firstStored(long workspaceId, List<Long> gone) {
        return stored.firstStored(workspaceId, gone.toArray(Long[]::new));
    }

    private void publish(long workspaceId, List<Long> gone, Instant since, @Nullable Instant to) {
        events.publishEvent(new ItemsErased(UUID.randomUUID(), workspaceId, Set.copyOf(gone), since, to));
    }
}
