package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class IntegrationActionErasureAdapter implements ConnectionDataErasure {
    private final AgentActionRepository actions;
    private final List<ActionDispatcher.Provider> providers;

    @Override
    public boolean covers(IntegrationKind kind) {
        return providers.stream().anyMatch(provider -> provider.provider().equals(kind.path()));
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

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        actions.eraseIntegration(ref.workspaceId(), ref.connectionId());
        return ErasureProgress.DONE;
    }
}
