package de.tum.cit.aet.hephaestus.work.scm.github.team;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.work.scm.github.team.dto.GitHubTeamEventDTO;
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
public class GitHubTeamRepositoryEventHandler implements ProviderEventHandler<GitHubTeamEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITHUB, "repository." + GitHubEventType.TEAM.getValue());

    private final GitHubTeamEventHandler delegate;

    GitHubTeamRepositoryEventHandler(GitHubTeamEventHandler delegate) {
        this.delegate = delegate;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubTeamEventDTO> payloadType() {
        return GitHubTeamEventDTO.class;
    }

    @Override
    public void handle(GitHubTeamEventDTO event, EventAttempt attempt) {
        delegate.dispatchTeamEvent(event, attempt::once);
    }
}
