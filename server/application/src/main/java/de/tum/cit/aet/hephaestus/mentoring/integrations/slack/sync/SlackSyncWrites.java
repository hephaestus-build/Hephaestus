package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync;

import de.tum.cit.aet.hephaestus.context.sync.SyncRunWriteCheck;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.Serial;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackSyncWrites {
    private final SyncRunWriteCheck writeCheck;
    private final SlackChannelLocks channels;
    private final SlackMonitoredChannelRepository repository;

    boolean stillActive(SlackMonitoredChannel channel) {
        Instant since = channel.getIngestAfter();
        return since != null
                && channel.getConnectionId() != null
                && repository.existsActivePeriod(
                        channel.getWorkspaceId(),
                        channel.getId(),
                        channel.getConnectionId(),
                        channel.getSlackTeamId(),
                        since);
    }

    /** A reply for a different channel or monitoring period no longer applies. */
    static final class Changed extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    @Transactional
    public void write(SlackMonitoredChannel channel, Runnable change) {
        check(channel, channel.getWorkspaceId());
        change.run();
    }

    /** Ingest opens its own transactions after it asks Slack for the author. Check each of them here too. */
    void check(SlackMonitoredChannel channel, long workspaceId) {
        if (workspaceId != channel.getWorkspaceId()) throw new Changed();
        writeCheck.checkWithConnection();
        var current = channels.hold(workspaceId, channel.getSlackChannelId()).orElseThrow(Changed::new);
        if (!current.getId().equals(channel.getId())
                || !Objects.equals(current.getConnectionId(), channel.getConnectionId())
                || !current.getSlackTeamId().equals(channel.getSlackTeamId())
                || current.getConsentState() != channel.getConsentState()
                || !Objects.equals(current.getIngestAfter(), channel.getIngestAfter())) throw new Changed();
    }
}
