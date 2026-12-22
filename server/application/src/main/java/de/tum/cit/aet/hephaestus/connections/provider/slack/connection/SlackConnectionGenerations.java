package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.BindingGenerations;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class SlackConnectionGenerations implements BindingGenerations {

    private final SlackConnectionRepository connections;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold<ActiveBinding> holdActive(long workspaceId, long connectionId) {
        return Hold.skipped(
                connections
                        .lockActive(workspaceId, connectionId)
                        .map(binding -> new ActiveBinding(binding.getTeamId(), binding.getGeneration())),
                () -> connections.isActive(workspaceId, connectionId));
    }
}
