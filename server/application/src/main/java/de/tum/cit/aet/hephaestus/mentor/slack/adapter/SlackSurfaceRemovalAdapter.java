package de.tum.cit.aet.hephaestus.mentor.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.SurfaceRemovals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Stored Slack entries must stay withheld also when the operator disables Slack. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackSurfaceRemovalAdapter implements SurfaceRemovals {
    private final ConnectionQueries.Removed connections;

    @Override
    public Optional<Instant> removedAt(long workspaceId) {
        return connections.removedAt(workspaceId, IntegrationKind.SLACK);
    }
}
