package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends in each session the answers and notes that rest on a document, when the document is gone. What rests only on
 * other work stays, and a document that only became too old ends nothing.
 */
@Component
@ConditionalOnServerRole
@Order(2) // After Reviews, which also tells the sessions of the results that rest on the documents.
@RequiredArgsConstructor
class DocumentSessionErasure implements ItemErasure, ConnectionDataErasure {
    /** As {@link CopyEnds} gives a look that began before the erasure committed. */
    private static final Duration OPEN_LOOKS = Duration.ofMinutes(5);

    private final ItemIndexService items;
    private final ToolDisconnects sessions;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseDocuments(WorkspaceConnectionRef source, Collection<Long> sourceIds, Reason reason) {
        if (reason == Reason.TOO_OLD) return;
        var gone = items.documentImports(source, sourceIds);
        if (!gone.isEmpty())
            sessions.forgetItems(source.workspaceId(), Set.copyOf(gone), items.firstStored(source.workspaceId(), gone));
    }

    /** The integration of a conversation tool tells the sessions of the end of its own threads. */
    @Override
    public void erase(long workspaceId, ItemKind kind, Collection<Long> sourceIds, Reason reason) {}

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
        var gone = items.imports(ref);
        if (!gone.isEmpty())
            sessions.forgetItems(ref.workspaceId(), Set.copyOf(gone), items.firstStored(ref.workspaceId(), gone));
        return ErasureProgress.DONE;
    }

    /** A document that a later connection brought is another item, so its answers stay. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void repeatOutside(WorkspaceConnectionRef ref, Instant erasedAt) {
        List<Long> gone = items.imports(ref);
        if (gone.isEmpty()) return;
        var since = items.firstStored(ref.workspaceId(), gone);
        if (since.isBefore(erasedAt))
            sessions.forgetItems(ref.workspaceId(), Set.copyOf(gone), since, erasedAt.plus(OPEN_LOOKS));
    }
}
