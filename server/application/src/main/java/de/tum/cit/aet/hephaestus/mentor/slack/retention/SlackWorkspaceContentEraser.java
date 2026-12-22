package de.tum.cit.aet.hephaestus.mentor.slack.retention;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorWorkspaceErasure;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ConversationFeedbackErasure;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erase raw and derived data in the caller's transaction, using {@link ConversationFeedbackErasure} across the module
 * boundary. The Hephaestus messages written in Slack are erased and the Slack DM identities of Hephaestus conversations are
 * forgotten; the conversations stay.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackWorkspaceContentEraser {

    private final SlackMessageRepository slackMessageRepository;
    private final SlackThreadRepository slackThreadRepository;
    private final SlackMonitoredChannelRepository slackMonitoredChannelRepository;
    private final ConversationEntryService conversationEntries;
    private final ConversationContextFence contextFence;
    private final ConversationService conversations;
    private final ConversationFeedbackErasure conversationFeedbackErasure;
    private final AgentActions actions;
    private final StoredEvents events;
    private final MentorWorkspaceErasure mentorRows;
    private final SlackPersonalContextGrantRepository personalContext;

    /** Idempotent: an already-erased (or never-populated) workspace deletes 0 rows. */
    @Transactional
    public void eraseWorkspace(long workspaceId) {
        actions.eraseKinds(
                workspaceId,
                List.of(
                        ActionKind.SLACK_NOTICE,
                        ActionKind.SLACK_JOIN,
                        ActionKind.SLACK_CONSENT,
                        ActionKind.MENTOR_EFFECT));
        // A channel erasure locks its channel row, then the fence, then its events: this erasure keeps that order.
        slackMonitoredChannelRepository.lockByWorkspaceId(workspaceId);
        contextFence.exclude(List.of(workspaceId));
        events.deleteQueuedAndHandledByHeader(
                workspaceId, IntegrationKind.SLACK, ProviderEvent.PRODUCER, Producer.MENTOR.name());
        conversationFeedbackErasure.eraseAllConversationForWorkspace(workspaceId);
        slackMessageRepository.deleteByWorkspaceId(workspaceId);
        slackThreadRepository.deleteByWorkspaceId(workspaceId);
        slackMonitoredChannelRepository.deleteByWorkspaceId(workspaceId);
        conversationEntries.redactSlackEntries(workspaceId);
        // The tool results that could have copied a channel message go with the messages they copied.
        conversationEntries.redactCopyingToolResults(workspaceId, null, true);
        conversations.clearSlackIdentities(workspaceId);
        // A person's choice about their channel messages stays until the workspace is purged: after a reconnect, a
        // channel's history is read again.
        mentorRows.eraseSlackRows(workspaceId);
        // A reconnect starts without any grant: its owner chooses again.
        var _ = personalContext.deleteByWorkspaceId(workspaceId);
    }
}
