package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Holds a pull request, or a review of one, while a commit of the pinned range names somebody who is not known: nobody
 * can say whether that person allows the review. {@link ScmWorkCapture} asks the people who are known. A server without
 * Git mirrors reads no commit and no diff, so there is nobody to check.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmReviewHold {
    private final ScmWorkCapture workCapture;
    private final ReviewRepositoryPreparer preparer;
    private final ScmRangeAuthors rangeAuthors;
    private final ScmItemTransactions transactions;

    public Optional<ReviewRequestReason> hold(ItemSnapshot pinned, @Nullable UUID eventId) {
        if (!workCapture.readsCommits(pinned.item().kind())) return Optional.empty();
        var reviewed = transactions.read(() -> workCapture.reviewedRepository(pinned, eventId));
        ScmRangeAuthors.People people;
        try {
            people = rangeAuthors.of(preparer.prepareNow(reviewed));
        } catch (GitOperationException unreadable) {
            return unreadable(reviewed, unreadable);
        } catch (ItemCaptureException unreadable) {
            if (unreadable.code() != ItemCaptureCode.SOURCE_NOT_READY
                    && unreadable.code() != ItemCaptureCode.VERSION_UNAVAILABLE) throw unreadable;
            return unreadable(reviewed, unreadable);
        }
        return people.complete() ? Optional.empty() : Optional.of(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);
    }

    private static Optional<ReviewRequestReason> unreadable(
            ReviewRepositoryPreparer.Remote reviewed, RuntimeException cause) {
        log.warn(
                "Review waits for commits that cannot be read: workspaceId={}, repositoryId={}, error={}",
                reviewed.key().workspaceId(),
                reviewed.key().repositoryId(),
                cause.getClass().getSimpleName());
        return Optional.of(ReviewRequestReason.COMMITS_UNREADABLE);
    }
}
