package de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityResolution.State;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Writes one provider answer in one short transaction, with a record of each link it changes. */
@Service
@RequiredArgsConstructor
public class CommitIdentityResolutionService {

    /** Stands for "no user" in the change statements. A user id is never 0. */
    private static final long NO_USER = 0L;

    private final CommitIdentityResolutionRepository resolutions;
    private final CommitIdentityChangeRepository changes;
    private final CommitErasure erasure;
    private final Removals removals;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    /** The account that the provider named is erased by now. Nothing changed: apply {@link Answer.Erased}. */
    static final Result PERSON_ERASED = new Result("person_erased", 0);

    private static final Result SKIPPED = new Result("skipped", 0);

    public record Result(String outcome, int changedLinks) {}

    /**
     * Applies a provider's answer to the email of one queue row. An {@link Answer.Erased} changes only the commit of the
     * question. Remove the email from the other commits first.
     *
     * <p>It takes its locks as an erasure does: the person, then all questions, then all commits, each in one order.
     */
    @Transactional
    public Result apply(long resolutionId, long repositoryId, long providerId, String email, Answer answer) {
        return switch (answer) {
            case Answer.Account account -> applyAccount(resolutionId, repositoryId, providerId, email, account);
            case Answer.NoAccount ignored -> applyNoAccount(resolutionId, repositoryId, email);
            case Answer.Erased ignored -> applyErased(resolutionId, repositoryId, providerId, email);
        };
    }

    private Result applyAccount(
            long resolutionId, long repositoryId, long providerId, String email, Answer.Account account) {
        var person = new PersonIdentity(providerId, Long.toString(account.nativeId()), null);
        if (!removals.holdForWrite(List.of(person))) return PERSON_ERASED;
        if (!lock(resolutionId, repositoryId, email)) return SKIPPED;
        int changed = write(repositoryId, email, account.userId(), "resolved");
        return finish(resolutionId, State.RESOLVED, "resolved", changed);
    }

    private Result applyNoAccount(long resolutionId, long repositoryId, String email) {
        if (!lock(resolutionId, repositoryId, email)) return SKIPPED;
        int changed = write(repositoryId, email, NO_USER, "no_account");
        var result = finish(resolutionId, State.NO_ACCOUNT, "no_account", changed);
        // After the answer is applied, because it finds its email through the question. The delete can take the
        // question along, if it points at one of these rows.
        changes.deleteUnlinkedInErasedRoles(repositoryId, email);
        return result;
    }

    private Result applyErased(long resolutionId, long repositoryId, long providerId, String email) {
        var commitId = resolutions.findCommitId(resolutionId);
        if (commitId.isEmpty()) return SKIPPED;
        // The removal locks each question of the commit, so also this one.
        int cleared = erasure.removeEmailFrom(commitId.get(), providerId, email);
        // The removal can take the question along, if it points at a contributor row.
        if (resolutions.lockById(resolutionId).isEmpty()) return new Result("skipped", cleared);
        // A commit can keep the email for another person. A resolved question would be asked again on each run.
        var state = resolutions.holdsEmail(commitId.get(), repositoryId, email) ? State.NO_ACCOUNT : State.RESOLVED;
        return finish(resolutionId, state, "erased", cleared);
    }

    /** Locks all that a correction of this email changes. {@code false} when another attempt finished the question. */
    private boolean lock(long resolutionId, long repositoryId, String email) {
        resolutions.lockQuestionsBesideEmail(resolutionId, repositoryId, email);
        if (resolutions.lockById(resolutionId).isEmpty()) return false;
        resolutions.lockCommitsWithEmail(repositoryId, email);
        return true;
    }

    /** Ends the question of an email that an erasure removed while it waited. Nothing is left to ask about. */
    @Transactional
    public Result endErased(long resolutionId) {
        return resolutions.lockById(resolutionId).isEmpty()
                ? SKIPPED
                : finish(resolutionId, State.RESOLVED, "erased", 0);
    }

    /** Ends a question that can never be answered, or counts one attempt. It changes no link. */
    @Transactional
    public Result miss(long resolutionId, int attempts, int maxAttempts) {
        if (resolutions.lockById(resolutionId).isEmpty()) {
            return SKIPPED;
        }
        if (attempts + 1 >= maxAttempts) {
            return finish(resolutionId, State.UNANSWERED, "unanswered", 0);
        }
        resolutions.retryLater(resolutionId);
        return new Result("retry", 0);
    }

    private int write(long repositoryId, String email, long userId, String outcome) {
        var now = clock.instant();
        return changes.changeAuthors(repositoryId, email, userId, outcome, now)
                + changes.changeCommitters(repositoryId, email, userId, outcome, now)
                + changes.changeContributors(repositoryId, email, userId, outcome, now);
    }

    private Result finish(long resolutionId, State state, String outcome, int changedLinks) {
        resolutions.finish(resolutionId, state.name(), clock.instant());
        // The removal corrects the activity by itself. This event would take a person's fence after the commit locks.
        if (!outcome.equals("erased") && (state == State.RESOLVED || state == State.NO_ACCOUNT)) {
            events.publishEvent(new ScmDomainEvent.CommitIdentityCorrected(resolutionId));
        }
        return new Result(outcome, changedLinks);
    }
}
