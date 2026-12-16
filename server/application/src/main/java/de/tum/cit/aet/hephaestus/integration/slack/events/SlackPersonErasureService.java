package de.tum.cit.aet.hephaestus.integration.slack.events;

import de.tum.cit.aet.hephaestus.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationFeedbackErasure;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackPersonErasureService {

    private static final Logger log = LoggerFactory.getLogger(SlackPersonErasureService.class);

    private final SlackMessageRepository messageRepository;
    private final SlackThreadRepository threadRepository;
    private final ConversationFeedbackErasure conversationFeedbackErasure;
    private final AgentActions actions;
    private final ConnectionService connections;
    private final GitProviderRegistry providers;
    private final ConversationContextFence contextFence;
    private final ApplicationEventPublisher events;

    public SlackPersonErasureService(
            SlackMessageRepository messageRepository,
            SlackThreadRepository threadRepository,
            ConversationFeedbackErasure conversationFeedbackErasure,
            AgentActions actions,
            ConnectionService connections,
            GitProviderRegistry providers,
            ConversationContextFence contextFence,
            ApplicationEventPublisher events) {
        this.messageRepository = messageRepository;
        this.threadRepository = threadRepository;
        this.conversationFeedbackErasure = conversationFeedbackErasure;
        this.actions = actions;
        this.connections = connections;
        this.providers = providers;
        this.contextFence = contextFence;
        this.events = events;
    }

    /** The conversation results about a person, which an opt-out erases once the context fence is free. */
    public record OptOutResultErasure(long workspaceId, long accountId) {}

    @Transactional
    public void eraseAccount(long workspaceId, long accountId, @Nullable String slackUserId) {
        erasePersonInternal(workspaceId, accountId, slackUserId);
    }

    /**
     * Erases channel-ingestion data only. Slack user id handles unlinked users; account id additionally erases
     * derived conversation feedback for linked users.
     */
    @Transactional
    public void erasePerson(long workspaceId, @Nullable Long accountId, @Nullable String slackUserId) {
        erasePersonInternal(workspaceId, accountId, slackUserId);
    }

    /** Erases the durable actions addressed to this Slack user in the workspace's exact Slack team. */
    private void eraseRecipient(long workspaceId, String slackUserId) {
        connections
                .findSlackConfig(workspaceId)
                .map(config -> config.teamId())
                .filter(team -> !team.isBlank())
                .flatMap(team -> providers
                        .findProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL)
                        .map(provider -> new PersonIdentity(provider, slackUserId, team)))
                .ifPresent(recipient -> actions.eraseRecipient(workspaceId, recipient));
    }

    private void erasePersonInternal(long workspaceId, @Nullable Long accountId, @Nullable String slackUserId) {
        if (slackUserId != null && !slackUserId.isBlank()) eraseRecipient(workspaceId, slackUserId);
        int messagesBySlackId = slackUserId == null || slackUserId.isBlank()
                ? 0
                : messageRepository.deleteByWorkspaceIdAndAuthorSlackUserId(workspaceId, slackUserId);
        int messagesByAccountId =
                accountId == null ? 0 : messageRepository.deleteByWorkspaceIdAndAuthorAccountId(workspaceId, accountId);
        int threadsPruned = accountId == null ? 0 : threadRepository.pruneParticipant(workspaceId, accountId);
        // The person waits for this transaction, so another eraser's hold of the context fence must not roll it back:
        // the results go now if the fence is free, and after the commit otherwise.
        int derived = 0;
        boolean later = false;
        if (accountId != null) {
            if (contextFence.tryExclude(workspaceId)) {
                derived = conversationFeedbackErasure.eraseConversationFeedbackAboutUser(workspaceId, accountId);
            } else {
                later = true;
                events.publishEvent(new OptOutResultErasure(workspaceId, accountId));
            }
        }
        int messages = messagesBySlackId + messagesByAccountId;
        log.info(
                "Slack person erasure: workspace={} account={} slackUser={} → messages={} threadsPruned={} derivedRows={}"
                        + " derivedLater={}",
                workspaceId,
                accountId,
                slackUserId,
                messages,
                threadsPruned,
                derived,
                later);
    }

    /**
     * Erases the conversation results of an opt-out that found the context fence held. It waits for the fence, and a
     * lock timeout fails the publication, which the registry retries ({@code NotificationRedeliveryJob}). The erasure
     * selects the results again, so a retry erases what is there and an empty one does nothing.
     */
    @ApplicationModuleListener
    public void onOptOutResultErasure(OptOutResultErasure event) {
        contextFence.exclude(List.of(event.workspaceId()));
        int derived =
                conversationFeedbackErasure.eraseConversationFeedbackAboutUser(event.workspaceId(), event.accountId());
        log.info(
                "Slack person erasure of derived results: workspace={} account={} → derivedRows={}",
                event.workspaceId(),
                event.accountId(),
                derived);
    }
}
