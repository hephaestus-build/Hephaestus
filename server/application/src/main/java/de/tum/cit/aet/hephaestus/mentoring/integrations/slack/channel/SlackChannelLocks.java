package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel;

import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Locks a Slack channel for a change of its consent or for its erasure: the workspace, then the channel. Only after both
 * does the caller claim the step of a stored event or delete the channel's stored events.
 *
 * <p>A workspace purge deletes the stored events before it locks the channels. The workspace row, which both take first,
 * keeps the two apart: without it, each could hold what the other waits for.
 * {@code docs/contributor/transactions.mdx} § Lock in one order.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SlackChannelLocks {
    private final WorkspaceLocks workspaces;
    private final SlackMonitoredChannelRepository channels;

    /**
     * Shares the workspace in any state, then locks the channel, until the caller's transaction ends. Call it before the
     * step of a stored event is claimed. Empty when the workspace does not list the channel.
     */
    public Optional<SlackMonitoredChannel> hold(long workspaceId, String channelId) {
        workspaces.holdForErasure(List.of(workspaceId));
        return channels.findForUpdate(workspaceId, channelId);
    }

    /** Shares the workspace, then locks all its channels in ID order until the retention transaction ends. */
    public void holdAll(long workspaceId) {
        workspaces.holdForErasure(List.of(workspaceId));
        channels.lockByWorkspaceId(workspaceId);
    }
}
