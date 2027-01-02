package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The single authority on whether a monitored Slack channel may have content ingested — a channel flows to the
 * conversation substrate <strong>only</strong> when its {@link ConsentState} is {@code ACTIVE}. A channel with no
 * allow-list row, or one in any pre-consent / paused / revoked state, is denied (fails closed).
 *
 * <p>The consent decision lives in exactly one place: the ingest write-path ({@link SlackIngestService}) and any
 * projector/content-source that must honour consent share this gate rather than re-deriving
 * {@code state == ACTIVE} independently.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelConsentGate {

    private final MessageTeams teams;
    private final SlackMonitoredChannelRepository monitoredChannelRepository;

    public SlackChannelConsentGate(MessageTeams teams, SlackMonitoredChannelRepository monitoredChannelRepository) {
        this.teams = teams;
        this.monitoredChannelRepository = monitoredChannelRepository;
    }

    /**
     * @return {@code true} iff the channel's consent is {@code ACTIVE}. Fails closed: an absent row is treated
     *     as {@code PENDING} (denied).
     */
    @Transactional(readOnly = true)
    public boolean ingestAllowed(long workspaceId, String teamId, String channelId) {
        return isActive(workspaceId, teamId, channelId);
    }

    /** A delivery of an earlier installation cannot write to its successor. */
    @Transactional(readOnly = true)
    public boolean ingestAllowed(Receiver receiver, String teamId, String channelId) {
        return teams.findActive(receiver.workspaceId())
                        .filter(team -> team.teamId().equals(teamId)
                                && team.connection().connectionId() == receiver.connectionId())
                        .isPresent()
                && monitoredChannelRepository
                                .findConsentState(receiver.workspaceId(), receiver.connectionId(), teamId, channelId)
                                .orElse(ConsentState.PENDING)
                        == ConsentState.ACTIVE;
    }

    private boolean isActive(long workspaceId, String teamId, String channelId) {
        var team = teams.findActive(workspaceId).orElse(null);
        if (team == null || !teamId.equals(team.teamId())) return false;
        return (monitoredChannelRepository
                        .findConsentState(workspaceId, team.connection().connectionId(), teamId, channelId)
                        .orElse(ConsentState.PENDING)
                == ConsentState.ACTIVE);
    }
}
