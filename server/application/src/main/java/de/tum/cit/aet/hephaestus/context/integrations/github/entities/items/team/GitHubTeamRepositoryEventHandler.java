package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.dto.GitHubTeamEventDTO;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import org.springframework.stereotype.Component;

/**
 * Routes the repository-tier slice of GitHub {@code team} events.
 *
 * <p>The {@code added_to_repository} and {@code removed_from_repository} actions carry a
 * {@code repository} object, so the generic subject deriver keys them to {@code repository.team} rather
 * than {@code organization.team}. That key had no handler, so those permission-change events were
 * silently ACK-dropped by the consumer and only reconciled at the next full team sync.
 *
 * <p>This handler closes that gap by registering for {@code repository.team} and delegating to the same
 * {@link GitHubTeamEventHandler#dispatchTeamEvent} dispatch, so both subject tiers share one code path.
 * The two handlers never collide: created/edited/deleted deliveries carry no repository and arrive on
 * {@code organization.team}; added/removed deliveries always carry a repository and arrive here.
 */
@Component
public class GitHubTeamRepositoryEventHandler extends WorkEventHandling<GitHubTeamEventDTO> {

    private final GitHubTeamEventHandler delegate;

    GitHubTeamRepositoryEventHandler(GitHubTeamEventHandler delegate) {
        this.delegate = delegate;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "repository.team";
    }

    @Override
    protected Class<GitHubTeamEventDTO> payloadType() {
        return GitHubTeamEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubTeamEventDTO event, EventSteps attempt) {
        delegate.dispatchTeamEvent(delivery, event, writes -> writeOnce(attempt, writes));
    }
}
