package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class FigmaConnectionDataErasure implements ConnectionDataErasure {
    private final FigmaSelectionRepository rows;
    private final ItemImports imports;
    private final ConversationContextLocks context;

    @Override
    public boolean covers(IntegrationKind kind) {
        return IntegrationKind.FIGMA.equals(kind);
    }

    @Override
    public Rows rows() {
        return Rows.SOURCE;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.WORK, Erased.CONTEXT_PERMISSIONS);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(WorkspaceConnectionRef ref) {
        rows.hold(ref);
        rows.files(ref);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        context.requireExcluded(ref.workspaceId());
        rows.files(ref).forEach(item -> imports.withdraw(ref, item));
        rows.erase(ref);
        return ErasureProgress.DONE;
    }
}
