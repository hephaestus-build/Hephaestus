package de.tum.cit.aet.hephaestus.mentoring.integrations.github.issuecomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.integrations.github.feedback.GitHubCommentReplySink;
import de.tum.cit.aet.hephaestus.mentoring.scm.ReviewCommandPublisher;
import de.tum.cit.aet.hephaestus.mentoring.scm.ReviewCommandPublisher.Command;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommandStored;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Asks for the review that a comment on GitHub requests. Both methods run in the transaction that stores the comment, so
 * the comment and the request are saved together or not at all.
 */
@Component
@RequiredArgsConstructor
class GitHubReviewCommands {
    private final ReviewCommandPublisher commands;

    /** A comment that GitHub sent. Work has made every check of the comment itself. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onStored(ReviewCommandStored command) {
        if (!IntegrationKind.GITHUB.equals(command.kind())) return;
        commands.publish(new Command(
                command.kind(),
                command.workspaceId(),
                command.connectionId(),
                command.providerId(),
                command.pullRequestId(),
                command.authorId(),
                command.commentId(),
                GitHubCommentReplySink.address(command.repositoryPath(), command.pullRequestNumber())));
    }

    /** A comment that a sync found first. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onSynced(SyncedReviewCommand command) {
        if (!IntegrationKind.GITHUB.equals(command.kind()) || !commands.canRecover(command)) return;
        commands.publish(new Command(
                command.kind(),
                command.workspaceId(),
                command.connectionId(),
                command.providerId(),
                command.pullRequestId(),
                command.authorId(),
                command.commentId(),
                GitHubCommentReplySink.address(command.repositoryPath(), command.pullRequestNumber())));
    }
}
