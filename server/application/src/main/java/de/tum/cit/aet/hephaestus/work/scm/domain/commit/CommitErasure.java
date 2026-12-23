package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Removes an erased person from commits that no link connected to them. The person's own erasure finds a commit by its
 * link. A commit can hold only their email, or a wrong link beside it, and Git gives the email back with the next clone.
 * So the removal runs again each time the provider names the erased account beside an email. The email itself is stored
 * nowhere: each caller has it from the provider's answer.
 */
@Component
@RequiredArgsConstructor
public class CommitErasure {
    static final int BATCH_SIZE = 500;

    /** Stands for "leave no commit out". A commit id is never 0. */
    private static final long NO_COMMIT = 0L;

    private final CommitErasureRepository erasures;
    private final CommitRepository commits;
    private final ErasedScmPeople people;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** Whether this account of the provider belongs to an erased person. {@code false} admits a write about the account. */
    public boolean erased(long providerId, long nativeUserId) {
        return people.erased(providerId, nativeUserId);
    }

    /**
     * Removes the email when it belongs to an erased person: to the account that the provider names, or, without one, to
     * the account id in a numeric GitHub noreply address.
     *
     * @return whether the person is erased
     */
    public boolean removeIfErased(long providerId, @Nullable Long nativeUserId, String email) {
        Long subject = nativeUserId != null ? nativeUserId : CommitAuthorResolver.extractNativeIdFromNoreply(email);
        if (subject == null || !erased(providerId, subject)) return false;
        removeEmail(providerId, email);
        return true;
    }

    /**
     * Removes the email of an erased person from every commit of the provider, a batch in each transaction. In a caller's
     * transaction, every batch runs in that one.
     *
     * @return the number of links that this cleared
     */
    public int removeEmail(long providerId, String email) {
        return removeEmailExcept(providerId, email, NO_COMMIT);
    }

    /**
     * As {@link #removeEmail}, but one commit keeps the email: the caller removes it there with the record of the answer,
     * so a stop in between leaves a question that is asked again.
     */
    public int removeEmailExcept(long providerId, String email, long commitId) {
        if (email.isBlank()) return 0;
        int cleared = 0;
        long after = 0;
        List<Long> batch;
        do {
            batch = erasures.findCommitsWithEmail(providerId, email, commitId, after, BATCH_SIZE);
            if (batch.isEmpty()) break;
            List<Long> commitIds = batch;
            cleared += Objects.requireNonNull(transactions.execute(status -> remove(commitIds, email)));
            after = batch.getLast();
        } while (batch.size() == BATCH_SIZE);
        return cleared;
    }

    private int remove(List<Long> commitIds, String email) {
        erasures.lockQuestions(commitIds);
        erasures.lockCommits(commitIds);
        int cleared = erasures.markPlacesOfEmail(commitIds, email, clock.instant());
        erasures.deleteContributorsWithEmail(commitIds, email);
        events.publishEvent(new ScmDomainEvent.CommitAuthorsErased(commitIds));
        return cleared;
    }

    /** Marks a commit whose erased actors the provider named, and takes an erased author out of the activity with it. */
    public void markActors(long commitId, boolean author, boolean coAuthor, boolean committer) {
        commits.markErased(commitId, author, coAuthor, committer);
        if (author) events.publishEvent(new ScmDomainEvent.CommitAuthorsErased(List.of(commitId)));
    }
}
