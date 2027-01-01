package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.LARGE_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex.IssueLink;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations.Inventory;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for syncing GitHub issue dependency (blocked_by/blocking)
 * relationships.
 * <p>
 * GitHub's issue dependencies feature allows marking issues as blocked by other
 * issues, indicating that one issue must be resolved before another can be
 * worked on.
 * <p>
 * <b>Terminology:</b>
 * <ul>
 * <li><b>blocked issue</b> - The issue that cannot proceed until blockers are
 * resolved</li>
 * <li><b>blocking issue</b> - The issue that prevents work on another
 * issue</li>
 * </ul>
 * <p>
 * {@code issue_dependencies} deliveries apply single changes through {@link #processIssueDependencyEvent};
 * {@link #syncDependenciesForScope} reconciles every relationship through GraphQL.
 * <p>
 * This service implements the "find-or-create"
 * pattern for blocker issues. When a blocking issue doesn't exist locally (e.g.,
 * it's in a different repository or hasn't been synced yet), we create a stub
 * issue entity on-the-fly using the GraphQL response data. This ensures blocking
 * relationships are preserved even during incremental sync, before backfill completes.
 */
@Service
public class GitHubIssueDependencySyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueDependencySyncService.class);

    /** Document name for graphql-documents/GetIssueDependencies.graphql */
    private static final ListQuery<GHIssue> ISSUES = ListQuery.nodes(
                    "GetIssueDependencies", "repository.issues", GHIssue.class)
            .allCounted();

    private final IssueRepository issueRepository;
    private final RepositoryRepository repositoryRepository;
    private final IdentityProviderLookup identityProviders;
    private final SyncTargetProvider syncTargetProvider;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubIssueProcessor issueProcessor;
    private final SourceWrites sourceWrites;
    private final ScmWorkItemIndex index;
    private final GitHubReads reads;

    public GitHubIssueDependencySyncService(
            IssueRepository issueRepository,
            RepositoryRepository repositoryRepository,
            IdentityProviderLookup identityProviders,
            SyncTargetProvider syncTargetProvider,
            GitHubExceptionClassifier exceptionClassifier,
            SyncSchedulerProperties syncSchedulerProperties,
            GitHubIssueProcessor issueProcessor,
            SourceWrites sourceWrites,
            ScmWorkItemIndex index,
            GitHubReads reads) {
        this.index = index;
        this.reads = reads;
        this.issueRepository = issueRepository;
        this.repositoryRepository = repositoryRepository;
        this.identityProviders = identityProviders;
        this.syncTargetProvider = syncTargetProvider;
        this.exceptionClassifier = exceptionClassifier;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.issueProcessor = issueProcessor;
        this.sourceWrites = sourceWrites;
    }

    // WEBHOOK EVENT PROCESSING

    /**
     * Process an issue_dependencies webhook event.
     * <p>
     * Creates or removes blocking relationships based on the event type.
     *
     * @param blockedIssueId  row id of the issue being blocked
     * @param blockingIssueId row id of the issue doing the blocking
     * @param isBlock         true if creating a block, false if removing
     */
    @Transactional
    public void processIssueDependencyEvent(
            long workspaceId, long blockedIssueId, long blockingIssueId, boolean isBlock) {
        log.debug(
                "Received issue dependency event: blockedIssueId={}, blockingIssueId={}, isBlock={}",
                blockedIssueId,
                blockingIssueId,
                isBlock);

        Optional<Issue> blockedIssueOpt = issueRepository.findById(blockedIssueId);
        if (blockedIssueOpt.isEmpty()) {
            log.debug("Skipped dependency processing: reason=blockedIssueNotFound, issueId={}", blockedIssueId);
            return;
        }

        Optional<Issue> blockingIssueOpt = issueRepository.findById(blockingIssueId);
        if (blockingIssueOpt.isEmpty()) {
            log.debug("Skipped dependency processing: reason=blockingIssueNotFound, issueId={}", blockingIssueId);
            return;
        }

        index.block(workspaceId, link(blockedIssueOpt.get()), link(blockingIssueOpt.get()), isBlock);
    }

    private static IssueLink link(Issue issue) {
        return new IssueLink(issue.getRepository().getId(), issue.getId(), issue.getUpdatedAt());
    }

    // GRAPHQL BULK SYNC

    /**
     * Sync all issue dependencies for a scope via GraphQL.
     * <p>
     * <b>Transaction Strategy:</b> This method is NOT transactional at the top
     * level. GraphQL HTTP calls are made outside any transaction to avoid blocking
     * DB connections. Individual database writes use separate transactions.
     *
     * @param scopeId The scope to sync
     * @return Total relationships synced, or -1 if skipped due to cooldown
     */
    public int syncDependenciesForScope(Long scopeId) {
        var source = reads.begin(scopeId);
        SourceGrant grant = GitHubReads.writeGrant(source);
        Optional<SyncMetadata> metadataOpt = syncTargetProvider.getSyncMetadata(scopeId, grant.connection());
        if (metadataOpt.isEmpty()) {
            throw new IllegalArgumentException("Scope not found: " + scopeId);
        }

        SyncMetadata metadata = metadataOpt.get();
        if (!metadata.needsIssueDependenciesSync(syncSchedulerProperties.cooldownMinutes())) {
            log.debug(
                    "Skipped issue dependencies sync: reason=cooldownActive, scopeId={}, lastSyncedAt={}",
                    scopeId,
                    metadata.issueDependenciesSyncedAt());
            return -1;
        }

        var targets = syncTargetProvider.getSyncTargetsForScope(scopeId, IntegrationKind.GITHUB);
        if (targets.isEmpty()) return 0;

        var provider = identityProviders
                .findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for type=GITHUB, serverUrl="
                        + PersonSourceNamespace.GITHUB_DEFAULT_URL));
        Long serverId = Objects.requireNonNull(provider);
        int totalSynced = 0;
        int completeRepos = 0;

        for (var target : targets) {
            if (syncTargetProvider.isRepositoryUnavailable(scopeId, target.id())) continue;
            String repoNameWithOwner = target.repositoryNameWithOwner();
            Optional<Repository> repoOpt = repositoryRepository.findByNativeIdAndServerId(target.nativeId(), serverId);
            if (repoOpt.isEmpty()) {
                log.debug(
                        "Skipped dependency sync: reason=repositoryNotFound, repoName={}",
                        sanitizeForLog(repoNameWithOwner));
                continue;
            }

            try {
                var result = syncRepositoryDependencies(source, repoOpt.get(), scopeId, serverId);
                totalSynced += result.count();
                if (result.isCompleted()) completeRepos++;
            } catch (Exception e) {
                rethrowIfStopped(e);
                exceptionClassifier.recordFailure(e);
                log.warn(
                        "Failed to store dependency page: repoId={}",
                        repoOpt.get().getId(),
                        e);
            }
        }

        if (completeRepos == targets.size() && !Thread.currentThread().isInterrupted()) {
            syncTargetProvider.updateScopeSyncTimestamp(
                    scopeId, grant.connection(), WorkspaceSyncStates.Part.ISSUE_DEPENDENCIES, Instant.now());
        }

        log.info(
                "Completed issue dependency sync: scopeId={}, dependencyCount={}, incompleteRepoCount={}",
                scopeId,
                totalSynced,
                targets.size() - completeRepos);
        return totalSynced;
    }

    private SyncResult syncRepositoryDependencies(Grant source, Repository repository, Long scopeId, Long serverId) {
        var path =
                GitHubRepositoryNameParser.parse(repository.getNameWithOwner()).orElse(null);
        if (path == null) {
            log.warn("Skipped dependency sync: reason=invalidNameFormat, repoId={}", repository.getId());
            return SyncResult.abortedError(0);
        }
        var stored = new AtomicInteger();
        var stop = reads.pages(
                source,
                ISSUES.of("repository.databaseId", repository.getNativeId()),
                new Arguments(
                        Map.of("owner", path.owner(), "name", path.name()), Map.of(), new Page(LARGE_PAGE_SIZE, true)),
                page -> {
                    // A page with a hidden part would clear a relationship that still exists.
                    if (page.hidden()) return Stop.HIDDEN_ENTRY;
                    if (!page.items().stream().allMatch(GitHubIssueDependencySyncService::hasAllBlockers))
                        return Stop.UNREADABLE;
                    stored.addAndGet(sourceWrites.write(
                            GitHubReads.writeGrant(page.grant()),
                            () -> processIssueDependencies(page.items(), repository, scopeId, serverId)));
                    return null;
                });
        return stop == null ? SyncResult.completed(stored.get()) : SyncResult.abortedError(stored.get());
    }

    private static boolean hasAllBlockers(GHIssue issue) {
        var blockers = issue.getBlockedBy();
        return blockers != null
                && blockers.getNodes() != null
                && blockers.getNodes().size() == blockers.getTotalCount();
    }

    /** Stores one page of issues. The caller runs it in one transaction. */
    private int processIssueDependencies(List<GHIssue> issues, Repository repo, Long scopeId, Long serverId) {
        int synced = 0;
        for (var issue : issues) synced += processIssueDependencies(issue, repo, scopeId, serverId);
        return synced;
    }

    /**
     * Process dependencies for a single issue from the GraphQL response.
     * <p>
     * Implements find-or-create pattern: if the issue doesn't exist locally,
     * we create it from the GraphQL data. This ensures relationships are
     * preserved even before backfill completes.
     */
    private int processIssueDependencies(GHIssue graphQlIssue, Repository repo, Long scopeId, Long serverId) {
        if (graphQlIssue.getFullDatabaseId() == null) {
            return 0;
        }

        // Find or create the blocked issue
        Issue issue = findOrCreateIssue(graphQlIssue, repo, scopeId);
        if (issue == null) {
            return 0;
        }

        var root = link(issue);
        var duplicate = graphQlIssue.getDuplicateOf();
        if (duplicate == null) {
            index.duplicate(scopeId, root, null);
        } else {
            var canonical = references(List.of(duplicate), scopeId, serverId);
            if (!canonical.isEmpty()) index.duplicate(scopeId, root, canonical.getFirst());
        }
        var related = graphQlIssue.getRelatesTo();
        if (related != null && related.getNodes() != null && related.getNodes().size() == related.getTotalCount()) {
            var peers = references(related.getNodes(), scopeId, serverId);
            if (peers.size() == related.getTotalCount()) index.dependencies(scopeId, root, Inventory.RELATED, peers);
        }
        var blockedBy = graphQlIssue.getBlockedBy();
        var blockers = references(blockedBy.getNodes(), scopeId, serverId);
        if (blockers.size() != blockedBy.getTotalCount()) {
            // An inaccessible repository cannot establish which previous blockers disappeared.
            for (var blocker : blockers) index.block(scopeId, root, blocker, true);
            return 0;
        }
        return index.dependencies(scopeId, root, Inventory.BLOCKED_BY, blockers);
    }

    /**
     * Find an issue by repository and number, or create it from GraphQL data if it does not exist.
     * <p>
     * This implements the find-or-create pattern needed for dependency sync
     * to work during incremental sync, before backfill completes.
     * <p>
     * <b>Note:</b> Uses {@code processStub()} to create placeholder issues without
     * triggering domain events. These stubs will be hydrated with full data when
     * the regular issue sync runs.
     */
    @Nullable
    private Issue findOrCreateIssue(GHIssue graphQlIssue, Repository repo, Long scopeId) {
        if (graphQlIssue.getFullDatabaseId() == null) {
            return null;
        }

        long issueId = graphQlIssue.getFullDatabaseId().longValue();
        Optional<Issue> existingOpt =
                issueRepository.findByRepositoryIdAndNumber(repo.getId(), graphQlIssue.getNumber());
        if (existingOpt.isPresent()) {
            return existingOpt.get();
        }

        // Issue doesn't exist - create it from GraphQL data as a stub
        log.debug(
                "Creating stub issue from dependency sync: issueId={}, issueNumber={}, repoName={}",
                issueId,
                graphQlIssue.getNumber(),
                sanitizeForLog(repo.getNameWithOwner()));

        GitHubIssueDTO dto = GitHubIssueDTO.fromIssue(graphQlIssue);
        if (dto == null) {
            return null;
        }

        ProcessingContext context = ProcessingContext.forSync(scopeId, repo, IdentityProviderType.GITHUB);
        return issueProcessor.processStub(dto, context);
    }

    private List<IssueLink> references(List<GHIssue> blockerNodes, Long scopeId, Long serverId) {
        // Native IDs identify the provider response; resolved rows carry the local relationship IDs.
        Map<Long, GHIssue> blockerGraphQlData = new HashMap<>();
        Set<Long> expectedBlockerNativeIds = new HashSet<>();
        for (GHIssue blockerNode : blockerNodes) {
            if (blockerNode.getFullDatabaseId() != null) {
                long blockerId = blockerNode.getFullDatabaseId().longValue();
                expectedBlockerNativeIds.add(blockerId);
                blockerGraphQlData.put(blockerId, blockerNode);
            }
        }

        if (expectedBlockerNativeIds.isEmpty()) {
            return List.of();
        }

        List<Issue> existingBlockers =
                issueRepository.findAllIssuesByServerIdAndNativeIdIn(serverId, expectedBlockerNativeIds);
        Set<Long> foundBlockerNativeIds =
                existingBlockers.stream().map(Issue::getNativeId).collect(Collectors.toSet());

        // Find blockers that need to be created
        Set<Long> missingBlockerNativeIds = new HashSet<>(expectedBlockerNativeIds);
        missingBlockerNativeIds.removeAll(foundBlockerNativeIds);

        // Create missing blockers from GraphQL data
        List<Issue> createdBlockers = new ArrayList<>();
        for (Long missingId : missingBlockerNativeIds) {
            GHIssue blockerGraphQl = blockerGraphQlData.get(missingId);
            Issue createdBlocker = createBlockerIssue(blockerGraphQl, scopeId, serverId);
            if (createdBlocker != null) {
                createdBlockers.add(createdBlocker);
                log.debug(
                        "Created stub blocker issue: blockerId={}, blockerNumber={}",
                        createdBlocker.getId(),
                        createdBlocker.getNumber());
            }
        }

        // Combine existing and created blockers
        List<Issue> allBlockers = new ArrayList<>(existingBlockers);
        allBlockers.addAll(createdBlockers);
        return allBlockers.stream().map(GitHubIssueDependencySyncService::link).toList();
    }

    /**
     * Create a blocker issue from GraphQL data.
     * <p>
     * The blocker may be in a different repository than the blocked issue.
     * We use the repository reference from the GraphQL data to find or create
     * the repository and then create the issue in that repository.
     * <p>
     * <b>Note:</b> Uses {@code processStub()} to create placeholder issues without
     * triggering domain events. These stubs will be hydrated with full data when
     * the regular issue sync runs.
     */
    private @Nullable Issue createBlockerIssue(@Nullable GHIssue blockerGraphQl, Long scopeId, Long serverId) {
        if (blockerGraphQl == null || blockerGraphQl.getFullDatabaseId() == null) {
            return null;
        }

        // The blocker may be in a different repository
        Repository blockerRepo = resolveBlockerRepository(blockerGraphQl, serverId);
        if (blockerRepo == null) {
            log.debug(
                    "Skipped creating blocker: reason=repositoryNotFound, blockerId={}, blockerNumber={}",
                    blockerGraphQl.getFullDatabaseId(),
                    blockerGraphQl.getNumber());
            return null;
        }

        GitHubIssueDTO dto = GitHubIssueDTO.fromIssueWithRepository(blockerGraphQl);
        if (dto == null) {
            return null;
        }

        ProcessingContext context = ProcessingContext.forSync(scopeId, blockerRepo, IdentityProviderType.GITHUB);
        return issueProcessor.processStub(dto, context);
    }

    /**
     * Resolve the repository for a blocker issue.
     * <p>
     * The blocker issue may be in a different repository. We first try to find
     * it by the nameWithOwner from the GraphQL response. If not found and the
     * repository is within the same scope, we could create it - but for now
     * we just skip blockers in unknown repositories.
     */
    @Nullable
    private Repository resolveBlockerRepository(GHIssue blockerGraphQl, Long serverId) {
        if (blockerGraphQl.getRepository() == null) {
            return null;
        }

        String nameWithOwner = blockerGraphQl.getRepository().getNameWithOwner();
        if (nameWithOwner == null) {
            return null;
        }

        return repositoryRepository
                .findByNameWithOwnerAndServerId(nameWithOwner, serverId)
                .orElse(null);
    }
}
