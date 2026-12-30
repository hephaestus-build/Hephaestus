package de.tum.cit.aet.hephaestus.mentor.scm;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.work.spi.PullRequestItems;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ReviewCommandPublisher {
    private static final Logger log = LoggerFactory.getLogger(ReviewCommandPublisher.class);

    private final Optional<StoredEvents> inbox;
    private final Removals removals;
    private final PullRequestItems items;
    private final ApplicationEventPublisher events;
    private final RepositoryMonitorQuery monitors;

    public boolean canRecover(SyncedReviewCommand command) {
        String reason;
        if (inbox.isEmpty() || inbox.get().isTooLateToRespond(command.createdAt())) reason = "tooLate";
        else if (!monitors.workspacesMonitoring(command.providerId(), command.repositoryNativeId())
                .equals(List.of(command.workspaceId()))) reason = "sharedRepository";
        else return true;
        log.info(
                "Review command skipped: reason={}, workspaceId={}, commentId={}",
                reason,
                command.workspaceId(),
                command.commentId());
        return false;
    }

    public record Command(
            IntegrationKind kind,
            long workspaceId,
            long connectionId,
            long providerId,
            long pullRequestId,
            long authorId,
            long commentId,
            @Nullable String address) {}

    public void publish(Command command) {
        if (removals.isRemoved(command.providerId(), Long.toString(command.authorId()), null)) return;
        var item = items.find(command.workspaceId(), command.connectionId(), command.pullRequestId())
                .orElse(null);
        if (item == null) {
            log.info(
                    "Review command skipped: reason=noWorkspaceItem, workspaceId={}, pullRequestId={}, commentId={}",
                    command.workspaceId(),
                    command.pullRequestId(),
                    command.commentId());
            return;
        }
        events.publishEvent(new BotCommandReceivedEvent(
                command.kind(),
                command.workspaceId(),
                item.itemId(),
                command.providerId(),
                command.authorId(),
                command.commentId(),
                command.address()));
    }
}
