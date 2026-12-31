package de.tum.cit.aet.hephaestus.work.scm.domain.issue;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.work.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds the issues and pull requests that no longer exist in their tool, and erases them. An erasure cannot be undone,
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

    /** As {@link #findIssues}, for the pull requests. Their numbers can be a sequence of their own. */
    public ProvenDeletions findPullRequests(
            long repositoryId, Set<Integer> listed, IssueProof tool, BooleanSupplier stops) {
        return find(repositoryId, issues.findPullRequestsToProve(repositoryId), listed, tool, stops);
    }

    /**
     * Asks the tool for each of the {@code stored} items that its complete list does not have. For a tool that stores
     * its items in its own tables.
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
                deleted.issues().stream().map(StoredIssue::nativeId).toList());
        var context = EventContext.forSync(workspaceId, RepositoryRef.from(repository), provider, Instant.now());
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
     * Erases the issue with its comments and reviews, and what the item of each workspace kept of it. The caller
     * remembers the ID first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(Issue issue, EventContext context) {
        eraseOne(issue, context);
    }

    private void eraseOne(Issue issue, EventContext context) {
        // The listeners read the issue as it was, so it goes after them.
        if (issue instanceof PullRequest pullRequest) {
            events.publishEvent(new ScmDomainEvent.PullRequestDeleted(pullRequest.getId(), context));
            pullRequest.getReviews().stream()
                    .map(PullRequestReview::getId)
                    .sorted()
                    .forEach(review -> events.publishEvent(
                            new ScmDomainEvent.ReviewDeleted(review, pullRequest.getId(), context)));
        } else {
            events.publishEvent(new ScmDomainEvent.IssueDeleted(issue.getId(), context));
            issues.deleteClosingLinks(issue.getId());
        }
        issues.delete(issue);
    }
}
