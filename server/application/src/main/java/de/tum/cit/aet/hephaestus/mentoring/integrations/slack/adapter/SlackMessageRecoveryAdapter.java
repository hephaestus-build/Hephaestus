package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalMessagePlaces;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects;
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
    private final ToolDisconnects sources;
    private final PersonalMessagePlaces places;
    private final SlackDirectMessageGrants grants;

    SlackMessageRecoveryAdapter(
            SlackMessageRepository messages,
            SlackThreadRepository threads,
            ToolDisconnects sources,
            PersonalMessagePlaces places,
            SlackDirectMessageGrants grants,
            ApplicationEventPublisher events) {
        this.events = events;
        this.sources = sources;
        this.places = places;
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
        places.withdraw(workspaceId, slackTeamId, channelId, message);
        sources.forgetMessage(workspaceId, slackTeamId, channelId, message, at);
    }
}
