package de.tum.cit.aet.hephaestus.mentor.slack.events;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ConversationFeedbackErasure;
import java.util.List;
import java.util.Optional;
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
    private final MessageHistory history;
    private final GitProviderRegistry providers;
    private final ConversationContextFence contextFence;
    private final ApplicationEventPublisher events;
    private final SlackConversationIdentityResolver identities;

    public SlackPersonErasureService(
            SlackMessageRepository messageRepository,
            SlackThreadRepository threadRepository,
            ConversationFeedbackErasure conversationFeedbackErasure,
            AgentActions actions,
            MessageHistory history,
            GitProviderRegistry providers,
            ConversationContextFence contextFence,
            ApplicationEventPublisher events,
            SlackConversationIdentityResolver identities) {
        this.messageRepository = messageRepository;
        this.threadRepository = threadRepository;
        this.conversationFeedbackErasure = conversationFeedbackErasure;
        this.actions = actions;
        this.history = history;
        this.providers = providers;
        this.contextFence = contextFence;
        this.events = events;
        this.identities = identities;
    }

    /**
     * The conversation results about a person, which an opt-out erases once the context fence is free. The Slack
     * identity names the person again when the listener runs, because an absorption can move the results to another
     * account before then. Person erasure matches this publication on the account and on the identity.
     */
    public record OptOutResultErasure(
            long workspaceId,
            @Nullable Long accountId,
            @ContentFree @Nullable PersonIdentity subjectIdentity) {}

    @Transactional
    public void eraseAccount(long workspaceId, long accountId, @Nullable String slackUserId) {
        erasePersonInternal(workspaceId, accountId, slackUserId);
    }

    /**
     * The Slack identity selects messages and trials that copied them, also for an unlinked person.
     * A linked account also selects the conversation feedback about them.
     */
    @Transactional
    public void erasePerson(long workspaceId, @Nullable Long accountId, @Nullable String slackUserId) {
        erasePersonInternal(workspaceId, accountId, slackUserId);
    }

    /** The Slack user in the workspace's exact Slack team. */
    private Optional<PersonIdentity> slackIdentity(long workspaceId, @Nullable String slackUserId) {
        if (slackUserId == null || slackUserId.isBlank()) return Optional.empty();
        return history.findStored(workspaceId).stream()
                .findFirst()
                .map(StoredTeam::teamId)
                .flatMap(team -> providers
                        .findProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL)
                        .map(provider -> new PersonIdentity(provider, slackUserId, team)));
    }

    private static @Nullable PersonCopyIdentity copied(@Nullable PersonIdentity subject) {
        return subject == null
                ? null
                : new PersonCopyIdentity(
                        "SLACK",
                        SlackConversationIdentityResolver.SLACK_SERVER_URL,
                        subject.subject(),
                        subject.teamId());
    }

    private void erasePersonInternal(long workspaceId, @Nullable Long accountId, @Nullable String slackUserId) {
        PersonIdentity subject = slackIdentity(workspaceId, slackUserId).orElse(null);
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
        if (accountId != null || subject != null) {
            if (contextFence.tryExclude(workspaceId)) {
                derived = conversationFeedbackErasure.eraseConversationFeedbackAboutUser(
                        workspaceId, accountId, copied(subject));
            } else {
                later = true;
                events.publishEvent(new OptOutResultErasure(workspaceId, accountId, subject));
            }
        }
        // The durable actions addressed to this Slack user, after every row that they serve.
        if (subject != null) actions.eraseRecipient(workspaceId, subject);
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
     *
     * <p>It erases the results of the stored account first and only then reads the account that holds the Slack
     * identity now, also when a disconnect disabled the link. An absorption locks the results that it moves. The first
     * erasure locks the same rows, so it waits for the absorption to commit, and the read after it sees the moved
     * identity.
     */
    @ApplicationModuleListener
    public void onOptOutResultErasure(OptOutResultErasure event) {
        long workspaceId = event.workspaceId();
        contextFence.exclude(List.of(workspaceId));
        PersonIdentity subject = event.subjectIdentity();
        int derived = conversationFeedbackErasure.eraseConversationFeedbackAboutUser(
                workspaceId, event.accountId(), copied(subject));
        Long current = subject == null
                ? null
                : identities
                        .resolveLinkHolderAccountId(subject.teamId(), subject.subject())
                        .filter(account -> !account.equals(event.accountId()))
                        .orElse(null);
        if (current != null)
            derived += conversationFeedbackErasure.eraseConversationFeedbackAboutUser(workspaceId, current, null);
        log.info(
                "Slack person erasure of derived results: workspace={} account={} currentAccount={} → derivedRows={}",
                workspaceId,
                event.accountId(),
                current,
                derived);
    }
}
