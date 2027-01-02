package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Removes an email from the commits of a provider, a batch in each transaction. It asks nobody whether the person is
 * erased: that check wakes the sweep, which itself needs the commit stores that use this class.
 */
@Component
@RequiredArgsConstructor
class CommitEmailErasure {
    static final int BATCH_SIZE = 500;

    /** Stands for "leave no commit out". A commit id is never 0. */
    static final long NO_COMMIT = 0L;

    private final CommitErasureRepository erasures;
    private final CommitPersonAddresses addresses;
    private final ErasedAddresses erasedAddresses;
    private final TransactionTemplate transactions;

    /** Removes the email from every commit but one, with each link beside it. Returns the number of cleared links. */
    int remove(long serverId, String email, long exceptCommitId) {
        return inBatches(serverId, email, exceptCommitId, false);
    }

    int removeFromOne(long serverId, String email, long commitId) {
        return lockAndRemove(serverId, email, erasures.actorsOf(new Long[] {commitId}), false);
    }

    void mark(long commitId, boolean author, boolean coAuthor, boolean committer) {
        lock(List.of(commitId));
        eraseLocked(erasures.named(commitId, author, committer));
        if (coAuthor) erasures.eraseMessage(commitId);
    }

    /**
     * Removes the addresses of this person from each place on a commit that links nobody. The steps of the
     * erasure clear the linked places. It finds the addresses by the hashes that the admission kept: by now
     * the sweep can have emptied the profile that held one.
     *
     * <p>Call it after the erasure has waited for the writes that were open at its admission. An earlier call would miss
     * a commit whose writer looked for the address before the admission and commits after it. Call it after the search
     * for quotes too, because it clears the message that the search needs.
     */
    public void removeUnlinked(PersonScope person) {
        // The restriction and provider lookups need the organization of the request. Each write batch still commits
        // alone.
        var matches = Objects.requireNonNull(
                transactions.execute(status -> erasedAddresses.beingErased(person, erasures::unlinkedAddresses)));
        matches.forEach((serverId, found) -> {
            for (String address : found)
                if (Boolean.TRUE.equals(transactions.execute(status -> addresses.isNobodyElses(serverId, address))))
                    inBatches(serverId, address, NO_COMMIT, true);
        });
    }

    /** The addresses among the candidates whose unlinked places {@link #removeUnlinked} clears, by provider id. */
    Map<Long, Set<String>> unlinkedOf(PersonScope person, LongFunction<? extends Collection<String>> candidates) {
        var matches = new TreeMap<>(erasedAddresses.beingErased(person, candidates));
        matches.replaceAll((serverId, found) -> found.stream()
                .filter(address -> addresses.isNobodyElses(serverId, address))
                .collect(Collectors.toUnmodifiableSet()));
        return matches;
    }

    public void lock(List<Long> commitIds) {
        if (!commitIds.isEmpty()) lockActors(erasures.actorsOf(commitIds.toArray(Long[]::new)));
    }

    /** The next statement sees the account that a concurrent correction wrote before releasing these locks. */
    public void lockActors(List<Long> actors) {
        if (actors.isEmpty()) return;
        var ids = actors.toArray(Long[]::new);
        erasures.lockQuestions(ids);
        erasures.lockActors(ids);
        erasures.lockCommits(ids);
    }

    public List<Long> stillTheirs(List<Long> actors, Collection<Long> users) {
        return erasures.stillTheirs(actors.toArray(Long[]::new), users.toArray(Long[]::new));
    }

    public int eraseLocked(List<Long> actors) {
        return actors.isEmpty() ? 0 : erasures.erase(actors.toArray(Long[]::new));
    }

    private int lockAndRemove(long serverId, String email, List<Long> actors, boolean unlinked) {
        if (actors.isEmpty()) return 0;
        lockActors(actors);
        return eraseLocked(erasures.removable(serverId, email, actors, unlinked));
    }

    private int inBatches(long serverId, String email, long exceptCommitId, boolean unlinked) {
        int total = 0;
        long after = 0;
        while (true) {
            var batch = erasures.findActorsWithEmail(serverId, email, exceptCommitId, after, BATCH_SIZE);
            if (batch.isEmpty()) return total;
            total += Objects.requireNonNull(
                    transactions.execute(status -> lockAndRemove(serverId, email, batch, unlinked)));
            // A writer that held a commit can have added another name while this batch waited.
            // Look past the last actor even after a short batch.
            after = batch.getLast();
        }
    }
}
