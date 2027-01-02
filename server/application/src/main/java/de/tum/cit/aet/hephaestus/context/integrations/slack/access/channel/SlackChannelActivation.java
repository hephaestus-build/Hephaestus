package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionState;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelConsentService.SlackChannelActivatedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEvent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Settles a consent announcement against the channel's consent state. It reads and writes the database only, so
 * the announcement adapter can settle a row even when Slack is disabled.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackChannelActivation {

    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelConsentEventRepository events;
    private final ApplicationEventPublisher eventPublisher;
    private final Retention retention;

    @Transactional(readOnly = true)
    public boolean isCurrent(long workspaceId, SlackConsentAnnouncement announcement) {
        return channels.findByWorkspaceIdAndSlackChannelId(workspaceId, announcement.channelId())
                .filter(channel -> sameActivation(workspaceId, channel, announcement))
                .isPresent();
    }

    /** {@link #isCurrent}, and holds the channel until the caller's transaction commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdCurrent(long workspaceId, SlackConsentAnnouncement announcement) {
        return channels.findForUpdate(workspaceId, announcement.channelId())
                .filter(channel -> sameActivation(workspaceId, channel, announcement))
                .isPresent();
    }

    /**
     * The delivery key of each announcement that this channel setup can have posted. Each activation request posts
     * under a key of its own, so a retry has to look for the keys of the requests before it too.
     */
    @Transactional(readOnly = true)
    public Set<String> announcementKeys(long workspaceId, SlackConsentAnnouncement announcement) {
        String channelId = announcement.channelId();
        Long setup = events.findLatestSetupRevision(workspaceId, channelId);
        return events.findActivationRevisions(workspaceId, channelId, setup == null ? 0L : setup).stream()
                .map(request -> SlackConsentAnnouncement.deliveryKey(workspaceId, request))
                .collect(Collectors.toUnmodifiableSet());
    }

    private boolean sameActivation(
            long workspaceId, SlackMonitoredChannel channel, SlackConsentAnnouncement announcement) {
        if (channel.getId() != announcement.channelRowId()
                || !channel.getSlackTeamId().equals(announcement.teamId())
                || !Objects.equals(channel.getConsentAnnouncementId(), announcement.marker())) return false;
        return channel.getConsentState() == ConsentState.ACTIVATING
                && Objects.equals(
                        events.findLatestActivationRevision(workspaceId, announcement.channelId()),
                        announcement.requestId());
    }

    /** Locks the channel of a request, before the outbox locks its announcement to end it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long workspaceId, long requestId) {
        events.findRequest(workspaceId, requestId)
                .ifPresent(request -> channels.findForUpdate(workspaceId, request.getSlackChannelId()));
    }

    /** Only the fenced action's settlement confirms a post or records a retryable domain failure. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(long workspaceId, long requestId, ActionState outcome, @Nullable Long postedMicros) {
        var request = events.findRequest(workspaceId, requestId);
        if (request.isEmpty()) return;
        String channelId = request.get().getSlackChannelId();
        var found = channels.findForUpdate(workspaceId, channelId);
        if (found.isEmpty()
                || found.get().getConsentState() != ConsentState.ACTIVATING
                || !Objects.equals(events.findLatestActivationRevision(workspaceId, channelId), requestId)) return;
        var channel = found.get();
        ConsentState next = outcome == ActionState.DONE ? ConsentState.ACTIVE : ConsentState.FAILED;
        if (next == ConsentState.ACTIVE) {
            Instant postedAt = postedAt(postedMicros);
            channel.setConsentAnnouncedAt(postedAt);
            // The channel's history is part of its context, as far back as Hephaestus keeps it.
            Instant ingestAfter = retention.historyCutoff(postedAt);
            channel.setIngestAfter(ingestAfter);
            channel.setLastHistorySyncedTs(SlackTs.ofInstant(ingestAfter));
            channel.setHistorySyncedAt(null);
            channel.setLastSyncError(null);
            channel.setArchivedAt(null);
            // Nothing of the history is read yet: until a sync completes the first window, no thread counts as whole.
            channel.setHistoryGapTs(SlackTs.ofInstant(Instant.now()));
        }
        channel.setConsentState(next);
        channels.save(channel);
        events.save(new SlackChannelConsentEvent(
                workspaceId,
                channelId,
                ConsentState.ACTIVATING,
                next,
                null,
                next == ConsentState.FAILED ? "Consent announcement was not confirmed" : null));
        if (next == ConsentState.ACTIVE)
            eventPublisher.publishEvent(new SlackChannelActivatedEvent(workspaceId, channelId, channel.getId(), false));
    }

    private static Instant postedAt(@Nullable Long postedMicros) {
        long micros = Objects.requireNonNull(postedMicros);
        return Instant.ofEpochSecond(micros / 1_000_000L, (micros % 1_000_000L) * 1_000L);
    }
}
