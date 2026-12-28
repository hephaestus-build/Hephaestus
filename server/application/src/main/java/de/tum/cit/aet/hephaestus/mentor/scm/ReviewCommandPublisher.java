package de.tum.cit.aet.hephaestus.mentor.scm;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmPullRequestItems;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ReviewCommandPublisher {
    private final Optional<StoredEvents> inbox;
    private final Removals removals;
    private final ScmPullRequestItems items;
    private final ApplicationEventPublisher events;

    public boolean isTooLateToRespond(@Nullable Instant createdAt) {
        return inbox.isEmpty() || inbox.get().isTooLateToRespond(createdAt);
    }

    public void publish(
            IntegrationKind kind,
            long workspaceId,
            long providerId,
            long pullRequestId,
            long authorId,
            long commentId,
            @Nullable String address) {
        if (removals.isRemoved(providerId, Long.toString(authorId), null)) return;
        var item = items.find(workspaceId, pullRequestId).orElse(null);
        if (item == null) return;
        events.publishEvent(new BotCommandReceivedEvent(
                kind, workspaceId, item.itemId(), providerId, authorId, commentId, address));
    }
}
