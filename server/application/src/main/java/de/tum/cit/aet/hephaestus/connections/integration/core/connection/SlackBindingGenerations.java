package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import de.tum.cit.aet.hephaestus.core.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.Hold;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads a Slack connection's authority from its guard row, never from the connection row. */
@Component
@RequiredArgsConstructor
class SlackBindingGenerations implements BindingGenerations {

    private final SlackBindingGuardRepository guards;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold<ActiveBinding> holdActive(long workspaceId, long connectionId) {
        return Hold.skipped(
                guards.lockActive(workspaceId, connectionId)
                        .map(binding -> new ActiveBinding(binding.getTeamId(), binding.getGeneration())),
                () -> guards.isActive(workspaceId, connectionId));
    }
}
