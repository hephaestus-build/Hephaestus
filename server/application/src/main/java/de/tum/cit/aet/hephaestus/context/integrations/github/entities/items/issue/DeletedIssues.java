package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds the issues that no longer exist in GitHub, and erases them. GitHub deletes no pull request. An erasure cannot be undone,
 * and an item can be absent from a list for many reasons. So the tool must say of each item itself that it does not
 * exist, while it shows the repository. Until then a missing item only has its mark.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeletedIssues {
    /** For one repository in one pass. The next pass can ask for others, because the order is random. */
    private static final int MOST_READS = 100;

    private final IssueRepository issues;
    private final DeletedItems deletedItems;
    private final ApplicationEventPublisher events;

    /**
     * Asks the tool for each stored issue that its complete list does not have, also for those with a mark. An issue that
     * was stored after the list was read is one of them, so the proof must also hold for an issue that is new.
     *
     * @param listed every number in the list
     */
    public ProvenDeletions findIssues(long repositoryId, Set<Integer> listed, IssueProof tool, BooleanSupplier stops) {
        return find(repositoryId, issues.findIssuesToProve(repositoryId), listed, tool, stops);
    }

    private static ProvenDeletions find(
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

    /**
     * Erases the items and remembers their IDs, so no later delivery stores one again. Call it in the transaction that
     * holds the connection of the reads.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(
            long workspaceId,
            Repository repository,
            IdentityProviderType provider,
            DeletedItemKind kind,
            ProvenDeletions deleted) {
        deletedItems.add(
                repository.getId(),
                kind,
                deleted.issues().stream()
                        .map(StoredIssue::nativeId)
                        .filter(Objects::nonNull)
                        .toList());
        var context = EventContext.forSync(workspaceId, repository.ref(), provider, Instant.now());
        // Two workspaces can erase the same issues at once, so both take them in one order.
        issues.findAllById(deleted.issues().stream().map(StoredIssue::id).toList()).stream()
                .sorted(Comparator.comparing(Issue::getId))
                .forEach(issue -> eraseOne(issue, context));
        log.info(
                "Erased items that no longer exist: provider={}, repositoryId={}, count={}",
                provider,
                repository.getId(),
                deleted.issues().size());
    }

    /**
     * Erases the issue with its comments, and what the item of each workspace kept of it. The caller
     * remembers the ID first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(Issue issue, EventContext context) {
        eraseOne(issue, context);
    }

    private void eraseOne(Issue issue, EventContext context) {
        // The listeners read the issue as it was, so it goes after them.
        events.publishEvent(new ScmDomainEvent.IssueDeleted(issue.getId(), context));
        issues.delete(issue);
    }
}
