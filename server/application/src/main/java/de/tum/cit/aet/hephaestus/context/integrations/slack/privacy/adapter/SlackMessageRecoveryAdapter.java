package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackMessageChanges;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Uses the repository directly, so erasure recovery works while Slack is turned off. */
@Component
@ConditionalOnServerRole
class SlackMessageRecoveryAdapter implements RestoredSlackMessageChanges {
    private final ApplicationEventPublisher events;
    private final SlackMessageRepository messages;

    private final SlackThreadRepository threads;
    private final ConversationCopies sources;
    private final SlackDirectMessageGrants grants;

    SlackMessageRecoveryAdapter(
            SlackMessageRepository messages,
            SlackThreadRepository threads,
            ConversationCopies sources,
            SlackDirectMessageGrants grants,
            ApplicationEventPublisher events) {
        this.events = events;
        this.sources = sources;
        this.grants = grants;
        this.threads = threads;
        this.messages = messages;
    }

    @Override
    public void stopDirectMessages() {
        grants.clearRestoredGrants();
    }

    @Override
    @Transactional
    public boolean eraseAgain(long workspaceId, long messageId, boolean deleted) {
        return erase(workspaceId, messageId, deleted);
    }

    @Override
    @Transactional
    public boolean eraseAgain(long workspaceId, String slackTeamId, String channelId, String message, boolean deleted) {
        return messages.findIdOf(workspaceId, slackTeamId, channelId, message)
                .map(id -> erase(workspaceId, id, deleted))
                .orElse(false);
    }

    private boolean erase(long workspaceId, long messageId, boolean deleted) {
        boolean changed = (deleted
                        ? messages.tombstoneAgain(workspaceId, messageId, Instant.now())
                        : messages.eraseEditedText(workspaceId, messageId))
                > 0;
        if (changed && deleted)
            threads.lockForMessage(workspaceId, messageId).ifPresent(id -> threads.recount(workspaceId, id));
        if (changed) {
            var address = messages.address(workspaceId, messageId).orElseThrow();
            events.publishEvent(new SourceErased(
                    workspaceId,
                    SlackDependencies.message(
                            workspaceId, address.getSlackTeamId(), address.getSlackChannelId(), address.getSlackTs())));
        }
        return changed;
    }

    /** The sessions hear of it after the commit, so this needs its own transaction: recovery has none. */
    @Override
    @Transactional
    public void forgetThreadAgain(long workspaceId, long itemId, Instant postedAt, Instant through) {
        sources.forgetItems(workspaceId, Set.of(itemId), postedAt, through);
    }

    /** As {@link #forgetThreadAgain}. */
    @Override
    @Transactional
    public void forgetAgain(long workspaceId, String slackTeamId, String channelId, String message, Instant at) {
        sources.forgetMessage(workspaceId, slackTeamId, channelId, message, at);
    }
}
