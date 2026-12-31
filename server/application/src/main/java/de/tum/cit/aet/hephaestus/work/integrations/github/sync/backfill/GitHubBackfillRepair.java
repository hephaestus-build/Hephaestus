package de.tum.cit.aet.hephaestus.work.integrations.github.sync.backfill;

import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.rethrowIfStopped;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.spi.BackfillRestartProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

/** Checks provider counts before reopening a completed historical scan. */
@Service
@RequiredArgsConstructor
@Slf4j
public class GitHubBackfillRepair {
    private final RepositoryRepository repositories;
    private final PullRequestRepository pullRequests;
    private final IssueRepository issues;
    private final GitHubGraphQlClientProvider clients;
    private final GitHubSyncProperties properties;
    private final BackfillRestartProvider backfillState;
    private final ActivityLedgerRepair ledger;
    private final RepositorySources repositorySources;
    private final SourceWrites sourceWrites;
    private final GitHubIssueCommentSyncService comments;
    // Tracks the cooldown for automatic provider probes. Manual repair bypasses it.
    private final Cache<Long, Boolean> inspections = Caffeine.newBuilder()
            .maximumSize(10000)
            .expireAfterWrite(Duration.ofHours(1))
            .build();

    public SyncTarget inspect(SyncTarget target, boolean manual) {
        if (!manual && (!target.isPullRequestBackfillComplete() || inspections.getIfPresent(target.id()) != null))
            return target;
        var repository = findRepository(target);
        if (repository.isEmpty()) {
            if (manual) throw new IllegalStateException("Stored repository not found");
            return target;
        }
        var repo = repository.get();
        if (manual) {
            // Comment parents before the ledger: the activity read groups a comment by its stored parent.
            comments.repairCanonicalParents(repo.getId());
            ledger.reconcileRepository(target.scopeId(), repo.getId());
        }
        if (!target.isPullRequestBackfillComplete()) return target;
        if (!manual && recentlyScanned(target)) return target;
        if (!manual && !isSuspicious(target, repo)) return target;
        if (!manual && inspections.asMap().putIfAbsent(target.id(), true) != null) return target;
        try {
            var name = GitHubRepositoryNameParser.parse(repo.getNameWithOwner());
            if (name.isEmpty()) return target;
            var grant = sourceWrites.begin(target.scopeId(), IntegrationKind.GITHUB);
            var response = ScmGraphQlRead.execute(
                    clients.forConnection(target.scopeId(), grant.connection(), properties.graphqlTimeout())
                            .documentName("GetRepositoryPullRequestLatestUpdate")
                            .variable("owner", name.get().owner())
                            .variable("name", name.get().name()));
            if (response == null || !response.isValid()) {
                if (manual) throw new IllegalStateException("Provider coverage check returned no valid response");
                return target;
            }
            var total = response.field("repository.pullRequests.totalCount").toEntity(Integer.class);
            if (total == null) {
                if (manual) throw new IllegalStateException("Provider coverage check returned no pull request count");
                return target;
            }
            long stored = count(repo);
            boolean unfinishedDiscussions = manual && pullRequests.existsUnfinishedDiscussionRead(repo.getId());
            boolean unknownIssueCounts = manual && issues.existsUnknownCommentCount(target.scopeId(), repo.getId());
            if (!BackfillRestartProvider.hasMaterialGap(stored, total) && !unfinishedDiscussions && !unknownIssueCounts)
                return target;
            var restarted = backfillState.restartCompletedBackfill(
                    target.scopeId(), target.id(), total, stored, unfinishedDiscussions || unknownIssueCounts);
            if (restarted.isPresent()) {
                log.info(
                        "Restarted incomplete historical scan: workspaceId={}, syncTargetId={}, providerCount={}",
                        target.scopeId(),
                        target.id(),
                        total);
                return restarted.get();
            }
            if (manual) throw new IllegalStateException("Historical repair restart was not admitted");
        } catch (RuntimeException e) {
            rethrowIfStopped(e);
            if (manual) throw e;
            log.warn(
                    "Historical coverage check failed: workspaceId={}, syncTargetId={}",
                    target.scopeId(),
                    target.id(),
                    e);
        }
        return target;
    }

    private static boolean recentlyScanned(SyncTarget target) {
        return target.backfillLastRunAt() != null
                && target.backfillLastRunAt().isAfter(Instant.now().minus(Duration.ofDays(1)));
    }

    /** A complete row count can hide an interrupted discussion. Check it without a provider request. */
    boolean needsDiscussionRepair(SyncTarget target) {
        if (recentlyScanned(target) || inspections.getIfPresent(target.id()) != null) return false;
        var repo = findRepository(target);
        if (repo.isEmpty()) return false;
        if (!pullRequests
                .findPartialDiscussions(repo.get().getId(), Integer.MAX_VALUE, Limit.of(1))
                .isEmpty()) return true;
        if (!isSuspicious(target, repo.get())) inspections.put(target.id(), true);
        return false;
    }

    public Optional<Repository> findRepository(SyncTarget target) {
        return ScmReadTarget.providerId(repositorySources, target.scopeId(), IntegrationKind.GITHUB)
                .flatMap(providerId -> repositories.findByNativeIdAndProviderId(target.nativeId(), providerId));
    }

    private boolean isSuspicious(SyncTarget target, Repository repo) {
        var highWaterMark = target.pullRequestBackfillHighWaterMark();
        return highWaterMark != null && BackfillRestartProvider.hasMaterialGap(count(repo), highWaterMark);
    }

    private long count(Repository repo) {
        return pullRequests.countStoredByRepositoryId(repo.getId());
    }
}
