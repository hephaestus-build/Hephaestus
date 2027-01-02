package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lombok.extern.slf4j.Slf4j;

/**
 * Finds the issues and changes that no longer exist in their tool. An erasure cannot be undone, and an item can be
 * absent from a list for many reasons. So the tool must say of each item itself that it does not exist, while it shows
 * the repository. Until then a missing item only has its mark.
 */
@Slf4j
public final class DeletedIssues {
    /** For one repository in one pass. The next pass can ask for others, because the order is random. */
    private static final int MOST_READS = 100;

    private DeletedIssues() {}

    /**
     * Asks the tool for each stored item that its complete list does not have, also for those with a mark. An item that
     * was stored after the list was read is one of them, so the proof must also hold for an item that is new.
     *
     * @param listed every number in the list
     */
    public static ProvenDeletions find(
            long repositoryId, List<StoredIssue> stored, Set<Integer> listed, IssueProof tool, BooleanSupplier stops) {
        var missing = RepeatedOutage.inRandomOrder(stored.stream()
                .filter(issue -> !listed.contains(issue.number()))
                .toList());
        if (missing.isEmpty()) return ProvenDeletions.NONE;
        var deleted = new ArrayList<StoredIssue>();
        boolean complete = true;
        try {
            if (!tool.showsRepository()) return ProvenDeletions.NONE;
            var outage = new RepeatedOutage();
            for (var issue : missing.subList(0, Math.min(MOST_READS, missing.size()))) {
                if (stops.getAsBoolean()) return ProvenDeletions.NONE;
                try {
                    if (tool.isGone(issue)) deleted.add(issue);
                    outage.answered();
                } catch (ConnectionEndedException ended) {
                    throw ended;
                } catch (RuntimeException failure) {
                    tool.rethrowIfStopped(failure);
                    complete = false;
                    outage.failed(failure);
                    if (!TransientFailures.isTransient(failure) || outage.endsThePass()) break;
                }
            }
            // The access can end between the reads, and the tool then names each issue as missing.
            if (deleted.isEmpty() || !tool.showsRepository()) return new ProvenDeletions(List.of(), complete);
        } catch (ConnectionEndedException ended) {
            throw ended;
        } catch (RuntimeException failure) {
            tool.rethrowIfStopped(failure);
            log.warn(
                    "Could not check the missing items of a repository, erased nothing: repositoryId={}, error={}",
                    repositoryId,
                    failure.getClass().getSimpleName());
            return new ProvenDeletions(List.of(), false);
        }
        return new ProvenDeletions(List.copyOf(deleted), complete);
    }
}
