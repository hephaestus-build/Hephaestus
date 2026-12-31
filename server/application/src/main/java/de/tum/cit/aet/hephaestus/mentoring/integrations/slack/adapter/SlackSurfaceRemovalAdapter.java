package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.SurfaceRemovals;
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
    private final MessageHistory history;

    @Override
    public Optional<Instant> removedAt(long workspaceId) {
        return history.removedAt(workspaceId);
    }
}
