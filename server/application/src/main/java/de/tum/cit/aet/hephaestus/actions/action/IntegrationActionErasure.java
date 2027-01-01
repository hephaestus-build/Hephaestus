package de.tum.cit.aet.hephaestus.actions.action;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class IntegrationActionErasure implements ConnectionDataErasure {
    private final AgentActionRepository actions;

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

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        actions.eraseIntegration(ref.workspaceId(), ref.connectionId());
        return ErasureProgress.DONE;
    }
}
