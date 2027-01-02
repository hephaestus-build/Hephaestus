package de.tum.cit.aet.hephaestus.reviews.triggers.scm;

import de.tum.cit.aet.hephaestus.context.connections.contract.ResponseWindow;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PullRequestItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommandStored;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncedReviewCommand;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.triggers.events.BotCommandReceivedEvent;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Asks for the review that a comment on a pull request or merge request requests. Both listeners run in the transaction
 * that stores the comment, so the comment and the request are saved together or not at all.
 */
@Component
@RequiredArgsConstructor
class ReviewCommands {
    private static final Logger log = LoggerFactory.getLogger(ReviewCommands.class);

    private final Optional<ResponseWindow> window;
    private final Removals removals;
    private final PullRequestItems items;
    private final ApplicationEventPublisher events;
    private final RepositoryMonitors monitors;

    /** A comment that the tool sent. Work has made every check of the comment itself. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onStored(ReviewCommandStored command) {
        request(command);
    }

    /** A comment that a sync found first. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onSynced(SyncedReviewCommand command) {
        if (!canRecover(command)) return;
        request(new ReviewCommandStored(
                command.kind(),
                command.workspaceId(),
                command.connectionId(),
                command.serverId(),
                command.pullRequestId(),
                command.authorId(),
                command.commentId(),
                command.thread()));
    }

    private boolean canRecover(SyncedReviewCommand command) {
        String reason;
        if (window.isEmpty() || window.get().isTooLateToRespond(command.createdAt())) reason = "tooLate";
        else if (!monitors.workspacesMonitoring(command.serverId(), command.repositoryNativeId())
                .equals(List.of(command.workspaceId()))) reason = "sharedRepository";
        else return true;
        log.info(
                "Review command skipped: reason={}, workspaceId={}, commentId={}",
                reason,
                command.workspaceId(),
                command.commentId());
        return false;
    }

    private void request(ReviewCommandStored command) {
        if (removals.isRemoved(command.serverId(), Long.toString(command.authorId()), null)) return;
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
                command.serverId(),
                command.authorId(),
                command.commentId(),
                command.thread()));
    }
}
