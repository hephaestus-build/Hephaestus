package de.tum.cit.aet.hephaestus.integration.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ConversationFeedbackErasure;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The opt-out that a participant's choice stores and erases, again, with no journal fact. It does what the live opt-out
 * does, and reads only the restored database: the identity link, the repositories and the practices port. Thus recovery
 * works while Slack is turned off.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackParticipantRecoveryAdapter implements RestoredSlackParticipants {
    private final SlackParticipantConsentRepository consents;
    private final SlackMessageRepository messages;
    private final SlackThreadRepository threads;
    private final ConversationFeedbackErasure feedback;
    private final AccountIdentityQuery accounts;
    private final GitProviderRegistry providers;
    private final AgentActions actions;
    private final ConversationContextFence contextFence;

    @Override
    @Transactional
    public void withdrawAgain(long workspaceId, String slackTeamId, String slackUserId, Instant decidedAt) {
        // The decision lock and the older-choice guard are the live path's: a later opt-in that the restore holds
        // stays.
        consents.lockDecision(workspaceId, slackUserId);
        consents.decide(workspaceId, slackUserId, true, decidedAt);
        Optional<Long> provider = providers.findProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL);
        provider.ifPresent(id -> actions.eraseRecipient(workspaceId, new PersonIdentity(id, slackUserId, slackTeamId)));
        // As the live opt-out: the outbox actions, then the context fence, then the messages and the derived results.
        contextFence.exclude(List.of(workspaceId));
        messages.deleteByWorkspaceIdAndAuthorSlackUserId(workspaceId, slackUserId);
        Optional<Long> account = provider.flatMap(id -> accounts.resolveHolderAccountId(id, slackUserId, slackTeamId));
        if (account.isEmpty()) return;
        long accountId = account.get();
        messages.deleteByWorkspaceIdAndAuthorAccountId(workspaceId, accountId);
        threads.pruneParticipant(workspaceId, accountId);
        feedback.eraseConversationFeedbackAboutUser(workspaceId, accountId);
    }
}
