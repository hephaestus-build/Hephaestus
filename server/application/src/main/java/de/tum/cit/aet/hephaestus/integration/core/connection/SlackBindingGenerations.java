package de.tum.cit.aet.hephaestus.integration.core.connection;

import de.tum.cit.aet.hephaestus.core.authority.spi.BindingGenerations;
import java.util.Optional;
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
    public Optional<Held> holdActive(long workspaceId, long connectionId) {
        return guards.lockActive(workspaceId, connectionId)
                .map(binding -> new Held(binding.getTeamId(), binding.getGeneration()));
    }
}
