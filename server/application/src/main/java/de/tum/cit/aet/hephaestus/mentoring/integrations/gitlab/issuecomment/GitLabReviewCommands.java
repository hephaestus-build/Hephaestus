package de.tum.cit.aet.hephaestus.mentoring.integrations.gitlab.issuecomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.integrations.gitlab.workspace.GitLabCommentReplySink;
import de.tum.cit.aet.hephaestus.mentoring.scm.ReviewCommandPublisher;
import de.tum.cit.aet.hephaestus.mentoring.scm.ReviewCommandPublisher.Command;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommandStored;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Asks for the review that a comment on GitLab requests. Both methods run in the transaction that stores the comment, so
 * the comment and the request are saved together or not at all.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
class GitLabReviewCommands {
    private final ReviewCommandPublisher commands;

    /** A comment that GitLab sent. Work has made every check of the comment itself. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onStored(ReviewCommandStored command) {
        if (!IntegrationKind.GITLAB.equals(command.kind())) return;
        commands.publish(new Command(
                command.kind(),
                command.workspaceId(),
                command.connectionId(),
                command.providerId(),
                command.pullRequestId(),
                command.authorId(),
                command.commentId(),
                GitLabCommentReplySink.address(command.pullRequestNativeId(), command.discussionId())));
    }

    /** A comment that a sync found first. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onSynced(SyncedReviewCommand command) {
        if (!IntegrationKind.GITLAB.equals(command.kind()) || !commands.canRecover(command)) return;
        String gid = command.discussionId();
        String prefix = "gid://gitlab/Discussion/";
        String discussion = gid != null && gid.startsWith(prefix) ? gid.substring(prefix.length()) : null;
        commands.publish(new Command(
                command.kind(),
                command.workspaceId(),
                command.connectionId(),
                command.providerId(),
                command.pullRequestId(),
                command.authorId(),
                command.commentId(),
                GitLabCommentReplySink.address(command.pullRequestNativeId(), discussion)));
    }
}
