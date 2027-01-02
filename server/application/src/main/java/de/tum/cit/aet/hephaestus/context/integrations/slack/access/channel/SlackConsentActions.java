package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEvent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Enqueues the announcement with its activation audit record, in the same transaction. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackConsentActions {
    private final AgentActions actions;
    private final SlackChannelConsentEventRepository events;
    private final ObjectMapper mapper;

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(SlackMonitoredChannel channel, SlackChannelConsentEvent request, boolean retry) {
        long workspace = channel.getWorkspaceId();
        long setup = setup(channel);
        enqueue(
                channel,
                request,
                Objects.requireNonNull(events.findFirstActivationTime(workspace, channel.getSlackChannelId(), setup)),
                retry,
                null);
    }

    /** Tells an active channel who can read it. A retry finds the post of an earlier request instead of a second one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueReadersNotice(SlackMonitoredChannel channel, SlackChannelConsentEvent request) {
        var entries =
                events.findReadersNoticeEntries(channel.getWorkspaceId(), channel.getSlackChannelId(), setup(channel));
        var first = entries.isEmpty() ? request : entries.getFirst();
        enqueue(channel, request, Objects.requireNonNull(first.getCreatedAt()), entries.size() > 1, true);
    }

    private long setup(SlackMonitoredChannel channel) {
        Long latest = events.findLatestSetupRevision(channel.getWorkspaceId(), channel.getSlackChannelId());
        return latest == null ? 0L : latest;
    }

    private void enqueue(
            SlackMonitoredChannel channel,
            SlackChannelConsentEvent request,
            Instant firstRequest,
            boolean retry,
            @Nullable Boolean readers) {
        long workspace = channel.getWorkspaceId();
        long requestId = Objects.requireNonNull(request.getId());
        UUID marker = Objects.requireNonNull(channel.getConsentAnnouncementId());
        var payload = new SlackConsentAnnouncement(
                channel.getSlackChannelId(),
                channel.getSlackTeamId(),
                channel.getId(),
                requestId,
                marker,
                SlackConsentAnnouncement.readFrom(firstRequest),
                retry,
                readers);
        actions.enqueue(ActionRequest.keyedByIdempotency(
                SlackMessageAdapter.CONSENT,
                workspace,
                SlackChannelJoinActions.lane(workspace, channel.getSlackChannelId()),
                SlackConsentAnnouncement.idempotencyKey(workspace, requestId),
                mapper.valueToTree(payload),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(firstRequest))));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancel(long workspaceId, String channelId) {
        actions.withdraw(workspaceId, SlackChannelJoinActions.lane(workspaceId, channelId));
    }
}
