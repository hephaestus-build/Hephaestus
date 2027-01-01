package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.function.ToIntFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Removes an email from the commits of a provider, a batch in each transaction. It asks nobody whether the person is
 * erased: that check wakes the sweep, which itself needs the commit stores that use this class.
 */
@Component
@RequiredArgsConstructor
public class CommitEmailErasure {
    static final int BATCH_SIZE = 500;

    /** Stands for "leave no commit out". A commit id is never 0. */
    static final long NO_COMMIT = 0L;

    private final CommitErasureRepository erasures;
    private final CommitPersonAddresses addresses;
    private final ErasedAddresses erasedAddresses;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** Removes the email from every commit but one, with each link beside it. Returns the number of cleared links. */
    int remove(long providerId, String email, long exceptCommitId) {
        return inBatches(providerId, email, exceptCommitId, commitIds -> removeFrom(commitIds, email));
    }

    /** As {@link #remove}, but only from this commit, in the caller's transaction. */
    int removeFromOne(long providerId, String email, long commitId) {
        return lockAndRemove(providerId, email, List.of(commitId), commitIds -> removeFrom(commitIds, email));
    }

    private int removeFrom(List<Long> commitIds, String email) {
        int cleared = erasures.markPlacesOfEmail(commitIds, email, clock.instant());
        erasures.deleteContributorsWithEmail(commitIds, email);
        return cleared;
    }

    /**
     * Removes the addresses of this person from each place on a commit that links nobody. The steps of the
     * erasure clear the linked places. It finds the addresses by the hashes that the admission kept: by now
     * the sweep can have emptied the profile that held one.
     *
     * <p>Call it after the erasure has waited for the writes that were open at its admission. An earlier call would miss
     * a commit whose writer looked for the address before the admission and commits after it.
     */
    public void removeUnlinked(PersonScope person) {
        // The restriction and provider lookups need the organization of the request. Each write batch still commits
        // alone.
        var matches = Objects.requireNonNull(
                transactions.execute(status -> erasedAddresses.beingErased(person, erasures::unlinkedAddresses)));
        matches.forEach((providerId, found) -> {
            for (String address : found)
                if (Boolean.TRUE.equals(transactions.execute(status -> addresses.isNobodyElses(providerId, address))))
                    inBatches(providerId, address, NO_COMMIT, commitIds -> {
                        int marked = erasures.markUnlinkedPlacesOfEmail(commitIds, address, clock.instant());
                        erasures.deleteUnlinkedContributorsWithEmail(commitIds, address);
                        return marked;
                    });
        });
    }

    /** Locks the questions of these commits and then the commits, each in the order of their ids, as a correction does. */
    public void lock(List<Long> commitIds) {
        if (commitIds.isEmpty()) return;
        var ids = commitIds.toArray(Long[]::new);
        erasures.lockQuestions(ids);
        erasures.lockCommits(ids);
    }

    private int lockAndRemove(long providerId, String email, List<Long> commitIds, ToIntFunction<List<Long>> removal) {
        lock(commitIds);
        // A writer that held a commit until now can have linked another person there.
        var removable = erasures.stillRemovable(providerId, email, commitIds);
        if (removable.isEmpty()) return 0;
        return removal.applyAsInt(removable);
    }

    private int inBatches(long providerId, String email, long exceptCommitId, ToIntFunction<List<Long>> removal) {
        int total = 0;
        long after = 0;
        List<Long> batch;
        do {
            batch = erasures.findCommitsWithEmail(providerId, email, exceptCommitId, after, BATCH_SIZE);
            if (batch.isEmpty()) break;
            List<Long> commitIds = batch;
            total += Objects.requireNonNull(
                    transactions.execute(status -> lockAndRemove(providerId, email, commitIds, removal)));
            after = batch.getLast();
        } while (batch.size() == BATCH_SIZE);
        return total;
    }
}
