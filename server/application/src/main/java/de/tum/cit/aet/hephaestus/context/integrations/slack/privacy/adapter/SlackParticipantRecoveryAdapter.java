package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.context.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackLooks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The opt-out that a participant's choice stores and erases, again, with no journal fact. It does what the live opt-out
 * does, and reads only the restored database: the identity link, the repositories, the inbox and the practices port. Thus recovery
 * works while Slack is turned off.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackParticipantRecoveryAdapter implements RestoredSlackParticipants {
    private final SlackParticipantConsentRepository consents;
    private final SlackChannelEvents channelEvents;
    private final ApplicationEventPublisher events;
    private final SlackMessageRepository messages;
    private final SlackThreadRepository threads;
    private final SlackChannelMembers members;
    private final ConversationFeedbackErasure feedback;
    private final AccountIdentityQuery accounts;
    private final GitProviderRegistry providers;
    private final AgentActions actions;
    private final ConversationContextLocks contextFence;
    private final SlackLooks looks;

    @Override
    @Transactional
    public void withdrawAgain(long workspaceId, String slackTeamId, String slackUserId, Instant decidedAt) {
        // The decision lock and the older-choice guard are the live path's: a later opt-in that the restore holds
        // stays.
        consents.lockDecision(workspaceId, slackTeamId, slackUserId);
        consents.decide(workspaceId, slackTeamId, slackUserId, true, decidedAt);
        channelEvents.endWaiting(workspaceId, slackTeamId, List.of(slackUserId));
        Optional<Long> provider = providers.findServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL);
        members.removePeople(workspaceId, slackTeamId, List.of(slackUserId));
        // As the live opt-out, but with the context fence first: no turn runs during a recovery.
        contextFence.exclude(List.of(workspaceId));
        Optional<Long> account = provider.flatMap(id -> accounts.resolveHolderAccountId(id, slackUserId, slackTeamId));
        var written = looks.written(workspaceId, slackTeamId, slackUserId, account.orElse(null));
        threads.forgetReplies(workspaceId, slackTeamId, slackUserId);
        int erased =
                messages.deleteByWorkspaceIdAndSlackTeamIdAndAuthorSlackUserId(workspaceId, slackTeamId, slackUserId);
        events.publishEvent(
                new SourceErased(workspaceId, SlackDependencies.author(workspaceId, slackTeamId, slackUserId)));
        if (account.isPresent()) {
            long accountId = account.get();
            events.publishEvent(
                    new SourceErased(workspaceId, SlackDependencies.account(workspaceId, slackTeamId, accountId)));
            erased += messages.deleteByWorkspaceIdAndSlackTeamIdAndAuthorAccountId(workspaceId, slackTeamId, accountId);
            threads.pruneParticipant(workspaceId, slackTeamId, accountId);
        }
        // As the live opt-out. Every look in a restored session is from before now.
        if (erased > 0) looks.forgetLooks(workspaceId, written);
        feedback.eraseConversationFeedbackAboutUser(
                workspaceId,
                account.orElse(null),
                new PersonCopyIdentity(
                        "SLACK",
                        provider.orElseThrow(
                                () -> new IllegalStateException("The restored database has no Slack server.")),
                        slackUserId,
                        slackTeamId));
        provider.ifPresent(id -> actions.eraseRecipient(workspaceId, new PersonIdentity(id, slackUserId, slackTeamId)));
    }
}
