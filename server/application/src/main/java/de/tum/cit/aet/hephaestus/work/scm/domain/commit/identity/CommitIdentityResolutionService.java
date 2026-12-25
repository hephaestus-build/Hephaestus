package de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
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
    private final PersonDataWriteFence fence;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public record Result(String outcome, int changedLinks) {}

    /** Applies a provider's answer to the email of one queue row. */
    @Transactional
    public Result apply(long resolutionId, long repositoryId, long providerId, String email, Answer answer) {
        if (resolutions.lockById(resolutionId).isEmpty()) {
            return new Result("skipped", 0);
        }
        return switch (answer) {
            case Answer.Account account -> {
                var person = new PersonIdentity(providerId, Long.toString(account.nativeId()), null);
                if (!fence.holdForWrite(List.of(person))) {
                    yield erased(resolutionId, providerId, email);
                }
                int changed = write(repositoryId, email, account.userId(), "resolved");
                yield finish(resolutionId, State.RESOLVED, "resolved", changed);
            }
            case Answer.NoAccount ignored -> {
                int changed = write(repositoryId, email, NO_USER, "no_account");
                var result = finish(resolutionId, State.NO_ACCOUNT, "no_account", changed);
                // After the answer is applied, because it finds its email through the question. The delete can take the
                // question along, if it points at one of these rows.
                changes.deleteUnlinkedInErasedRoles(repositoryId, email);
                yield result;
            }
            case Answer.Erased ignored -> erased(resolutionId, providerId, email);
        };
    }

    /** Ends the question of an email that an erasure removed while it waited. Nothing is left to ask about. */
    @Transactional
    public Result endErased(long resolutionId) {
        return resolutions.lockById(resolutionId).isEmpty()
                ? new Result("skipped", 0)
                : finish(resolutionId, State.RESOLVED, "erased", 0);
    }

    private Result erased(long resolutionId, long providerId, String email) {
        return finish(resolutionId, State.RESOLVED, "erased", erasure.removeEmail(providerId, email));
    }

    /** Ends a question that can never be answered, or counts one attempt. It changes no link. */
    @Transactional
    public Result miss(long resolutionId, int attempts, int maxAttempts) {
        if (resolutions.lockById(resolutionId).isEmpty()) {
            return new Result("skipped", 0);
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
        if (state == State.RESOLVED || state == State.NO_ACCOUNT) {
            events.publishEvent(new ScmDomainEvent.CommitIdentityCorrected(resolutionId));
        }
        return new Result(outcome, changedLinks);
    }
}
