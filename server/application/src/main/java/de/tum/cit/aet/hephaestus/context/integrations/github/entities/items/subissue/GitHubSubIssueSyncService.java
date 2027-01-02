package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.LARGE_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository.Related;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHSubIssuesSummary;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.scm.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for syncing sub-issue (parent-child) relationships from GitHub.
 * <p>
 * GitHub's sub-issues feature creates a hierarchical relationship between
 * issues.
 * This service handles:
 * <ul>
 * <li>Processing webhook events to update relationships in real-time</li>
 * <li>Scope-level GraphQL sync to fetch all relationships</li>
 * </ul>
 * <p>
 * <b>Architecture Notes:</b>
 * <ul>
 * <li>GraphQL calls are made OUTSIDE transactions to avoid blocking DB
 * connections</li>
 * <li>Database writes use separate transactions via REQUIRES_NEW</li>
 * <li>Uses Spring's {@code documentName()} for query loading</li>
 * <li>Respects sync cooldown to avoid excessive API calls</li>
 * </ul>
 * <p>
 * <b>ARCHITECTURE NOTE (Jan 2026):</b> This service implements the "find-or-create"
 * pattern for parent issues. When a parent issue doesn't exist locally (e.g.,
 * it's in a different repository or hasn't been synced yet), we create a stub
 * issue entity on-the-fly using the GraphQL response data. This ensures parent-child
 * relationships are preserved even during incremental sync, before backfill completes.
 *
 * @see GitHubSubIssuesEventHandler
 */
@Service
public class GitHubSubIssueSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubSubIssueSyncService.class);

    /** Document name for graphql-documents/GetSubIssuesForRepository.graphql */
    private static final ListQuery<GHIssue> ISSUES = ListQuery.nodes(
                    "GetSubIssuesForRepository", "repository.issues", GHIssue.class)
            .allCounted();

    private final IssueRepository issueRepository;
    private final RepositoryRepository repositoryRepository;
    private final IdentityProviderLookup identityProviders;
    private final SyncTargetProvider syncTargetProvider;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubIssueProcessor issueProcessor;
    private final SourceWrites sourceWrites;
    private final ApplicationEventPublisher events;
    private final ScmWorkItemIndex index;
    private final GitHubReads reads;

    public GitHubSubIssueSyncService(
            IssueRepository issueRepository,
            RepositoryRepository repositoryRepository,
            IdentityProviderLookup identityProviders,
            SyncTargetProvider syncTargetProvider,
            GitHubExceptionClassifier exceptionClassifier,
            SyncSchedulerProperties syncSchedulerProperties,
            GitHubIssueProcessor issueProcessor,
            SourceWrites sourceWrites,
            ScmWorkItemIndex index,
            ApplicationEventPublisher events,
            GitHubReads reads) {
        this.reads = reads;
        this.issueRepository = issueRepository;
        this.repositoryRepository = repositoryRepository;
        this.identityProviders = identityProviders;
        this.syncTargetProvider = syncTargetProvider;
        this.exceptionClassifier = exceptionClassifier;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.issueProcessor = issueProcessor;
        this.sourceWrites = sourceWrites;
        this.index = index;
        this.events = events;
    }

    // WEBHOOK EVENT PROCESSING

    /** Apply the native relationship and progress in the webhook transaction. */
    @Transactional
    public void processSubIssueEvent(
            long subIssueId,
            long parentIssueId,
            boolean isLink,
            @Nullable SubIssuesSummaryDTO parentSummary,
            ProcessingContext context) {
        var child = issueRepository.findById(subIssueId).orElse(null);
        var parent = issueRepository.findById(parentIssueId).orElse(null);
        if (child == null || parent == null) return;
        if (context.scopeId() == null) return;
        var change = index.parent(
                context.scopeId(),
                child.getRepository().getId(),
                subIssueId,
                child.getUpdatedAt(),
                isLink ? new Related(parentIssueId, parent.getRepository().getId()) : null,
                isLink ? null : parentIssueId);
        boolean relationshipChanged = change.changed();
        if (!relationshipChanged && parentSummary == null) return;
        var eventContext = context.event();
        if (relationshipChanged && isLink && change.previous() != null) {
            issueRepository.findById(change.previous()).ifPresent(previous -> {
                updateParentSummary(previous, null);
                publishProgress(previous, eventContext);
            });
        }
        boolean summaryChanged = updateParentSummary(parent, parentSummary);
        if (relationshipChanged || summaryChanged) publishProgress(parent, eventContext);
    }

    /** A child hook cannot certify that the stored child inventory is complete. */
    @Transactional
    public void invalidateParentCompletionOf(long issueId) {
        var parent = OrganizationJobs.currentWorkspace()
                .flatMap(workspace -> issueRepository
                        .findById(issueId)
                        .flatMap(child ->
                                index.parentId(workspace, child.getRepository().getId(), issueId)))
                .flatMap(issueRepository::findById)
                .orElse(null);
        if (parent == null) return;
        if (isStoredChildCount(parent, parent.getSubIssuesTotal(), parent.getSubIssuesCompleted())) return;
        parent.setSubIssuesCompleted(null);
        issueRepository.save(parent);
    }

    /**
     * Whether these counts say the same as the stored children. The evidence of a review names where its counts come
     * from, so a change of the source alone would end results that are still right.
     */
    private boolean isStoredChildCount(Issue parent, @Nullable Integer total, @Nullable Integer completed) {
        return total != null
                && completed != null
                && OrganizationJobs.currentWorkspace()
                        .filter(workspace ->
                                issueRepository.storedChildrenCount(workspace, parent.getId(), total, completed))
                        .isPresent();
    }

    private boolean updateParentSummary(Issue parent, @Nullable SubIssuesSummaryDTO summary) {
        Integer total = summary == null ? null : summary.total();
        Integer completed = summary == null ? null : summary.completed();
        boolean changed = !Objects.equals(parent.getSubIssuesTotal(), total)
                || !Objects.equals(parent.getSubIssuesCompleted(), completed);
        parent.setSubIssuesTotal(total);
        parent.setSubIssuesCompleted(completed);
        issueRepository.save(parent);
        return changed;
    }

    /** GitHub dates no link and no count. The parent's own update can be something else, such as a comment. */
    private void publishProgress(Issue parent, EventContext context) {
        events.publishEvent(new ScmDomainEvent.IssueUpdated(
                GitHubPayloads.issueData(parent), Set.of(ScmItemEvents.ISSUE_PROGRESS_FIELD), null, context, null));
    }

    private EventContext syncContext(Issue parent, Long scopeId) {
        return EventContext.forSync(scopeId, parent.getRepository().ref(), IdentityProviderType.GITHUB, Instant.now());
    }

    // GRAPHQL BULK SYNC

    /**
     * Sync all sub-issue relationships for a scope via GraphQL.
     * <p>
     * <b>Transaction Strategy:</b> This method is NOT transactional at the top
     * level.
     * GraphQL HTTP calls are made outside any transaction to avoid blocking DB
     * connections.
     * Individual database writes use separate transactions.
     * <p>
     * <b>Cooldown:</b> Respects sync cooldown to avoid excessive API calls.
     *
     * @param scopeId The scope to sync
     * @return total number of relationships synchronized, or -1 if skipped due to
     *         cooldown
     */
    public int syncSubIssuesForScope(Long scopeId) {
        // Load scope metadata via SPI
        var source = reads.begin(scopeId);
        SourceGrant grant = GitHubReads.writeGrant(source);
        Optional<SyncMetadata> metadataOpt = syncTargetProvider.getSyncMetadata(scopeId, grant.connection());
        if (metadataOpt.isEmpty()) {
            throw new IllegalArgumentException("Scope not found: " + scopeId);
        }

        SyncMetadata metadata = metadataOpt.get();

        // Check cooldown
        if (!metadata.needsSubIssuesSync(syncSchedulerProperties.cooldownMinutes())) {
            log.debug(
                    "Skipped sub-issues sync: reason=cooldownActive, scopeId={}, lastSyncedAt={}",
                    scopeId,
                    metadata.subIssuesSyncedAt());
            return -1;
        }

        var targets = syncTargetProvider.getSyncTargetsForScope(scopeId, IntegrationKind.GITHUB);
        if (targets.isEmpty()) return 0;

        var provider = identityProviders
                .findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for type=GITHUB, serverUrl="
                        + PersonSourceNamespace.GITHUB_DEFAULT_URL));
        Long serverId = Objects.requireNonNull(provider);

        log.info("Starting sub-issue sync: scopeId={}, repoCount={}", scopeId, targets.size());

        int totalLinked = 0;
        int completeRepos = 0;

        for (var target : targets) {
            if (syncTargetProvider.isRepositoryUnavailable(scopeId, target.id())) continue;
            String repoNameWithOwner = target.repositoryNameWithOwner();
            Optional<Repository> repoOpt = repositoryRepository.findByNativeIdAndServerId(target.nativeId(), serverId);
            if (repoOpt.isEmpty()) {
                log.debug(
                        "Skipped sub-issue sync: reason=repositoryNotFound, repoName={}",
                        sanitizeForLog(repoNameWithOwner));
                continue;
            }

            try {
                var result = syncSubIssuesForRepository(source, repoOpt.get(), scopeId);
                totalLinked += result.count();
                if (result.isCompleted()) completeRepos++;
            } catch (Exception e) {
                rethrowIfStopped(e);
                exceptionClassifier.recordFailure(e);
                log.warn(
                        "Failed to store sub-issue page: repoId={}",
                        repoOpt.get().getId(),
                        e);
            }
        }

        if (completeRepos == targets.size() && !Thread.currentThread().isInterrupted()) {
            syncTargetProvider.updateScopeSyncTimestamp(
                    scopeId, grant.connection(), WorkspaceSyncStates.Part.SUB_ISSUES, Instant.now());
        }

        log.info(
                "Completed sub-issue sync: scopeId={}, subIssueCount={}, incompleteRepoCount={}",
                scopeId,
                totalLinked,
                targets.size() - completeRepos);

        return totalLinked;
    }

    private SyncResult syncSubIssuesForRepository(Grant source, Repository repository, Long scopeId) {
        var path =
                GitHubRepositoryNameParser.parse(repository.getNameWithOwner()).orElse(null);
        if (path == null) {
            log.warn("Skipped sub-issue sync: reason=invalidNameFormat, repoId={}", repository.getId());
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
                    stored.addAndGet(sourceWrites.write(
                            GitHubReads.writeGrant(page.grant()),
                            () -> processIssueNodes(page.items(), repository, scopeId)));
                    return null;
                });
        return stop == null ? SyncResult.completed(stored.get()) : SyncResult.abortedError(stored.get());
    }

    /** Processes a page of issues. The caller runs each page in its own transaction. */
    int processIssueNodes(List<GHIssue> issues, Repository repository, Long scopeId) {
        int linkedCount = 0;
        var stored = storedIssues(repository, issues);
        var withParent = index.withParent(scopeId, repository.getId());

        for (var graphQlIssue : issues) {
            if (graphQlIssue.getParent() != null) {
                linkedCount += processParentRelationship(graphQlIssue, repository, scopeId, stored);
            } else if (graphQlIssue.getFullDatabaseId() != null) {
                Optional.ofNullable(stored.get(graphQlIssue.getNumber()))
                        .filter(child -> Objects.equals(
                                child.getNativeId(),
                                graphQlIssue.getFullDatabaseId().longValue()))
                        .filter(child -> withParent.contains(child.getId()))
                        .ifPresent(child -> {
                            var move = index.parent(
                                    scopeId, repository.getId(), child.getId(), child.getUpdatedAt(), null, null);
                            if (move.changed() && move.previous() != null) {
                                issueRepository.findById(move.previous()).ifPresent(previous -> {
                                    updateParentSummary(previous, null);
                                    publishProgress(previous, syncContext(previous, scopeId));
                                });
                            }
                        });
            }
        }
        // A summary from this page is authoritative even if a later node changed a stored relationship.
        for (var graphQlIssue : issues) {
            if (graphQlIssue.getSubIssuesSummary() != null) {
                processSubIssuesSummary(graphQlIssue, repository, scopeId, stored);
            }
        }

        return linkedCount;
    }

    private Map<Integer, Issue> storedIssues(Repository repository, List<GHIssue> issues) {
        if (issues.isEmpty()) return new HashMap<>();
        var numbers = issues.stream().map(GHIssue::getNumber).toList();
        return issueRepository.findByNumbers(repository.getId(), numbers).stream()
                .collect(Collectors.toMap(Issue::getNumber, Function.identity(), (one, _) -> one, HashMap::new));
    }

    /**
     * Process parent relationship for a sub-issue.
     * <p>
     * Implements find-or-create pattern: if the sub-issue or parent doesn't exist
     * locally, we create it from the GraphQL data. This ensures relationships are
     * preserved even before backfill completes.
     */
    private int processParentRelationship(
            GHIssue graphQlIssue, Repository repository, Long scopeId, Map<Integer, Issue> stored) {
        if (graphQlIssue.getFullDatabaseId() == null) {
            return 0;
        }
        GHIssue parentGraphQl = graphQlIssue.getParent();
        if (parentGraphQl == null || parentGraphQl.getFullDatabaseId() == null) {
            return 0;
        }

        // Find or create the sub-issue
        Issue subIssue = findOrCreateIssue(graphQlIssue, repository, scopeId, stored);
        if (subIssue == null) {
            return 0;
        }

        // Find or create the parent issue
        Issue parent = findOrCreateParentIssue(parentGraphQl, repository, scopeId);
        if (parent == null) {
            log.debug(
                    "Skipped parent relationship: reason=parentNotCreated, subIssueNumber={}, parentNumber={}",
                    graphQlIssue.getNumber(),
                    parentGraphQl.getNumber());
            return 0;
        }

        var move = index.parent(
                scopeId,
                repository.getId(),
                subIssue.getId(),
                subIssue.getUpdatedAt(),
                new Related(parent.getId(), parent.getRepository().getId()),
                null);
        if (!move.changed()) return 0;
        if (move.previous() != null) {
            issueRepository.findById(move.previous()).ifPresent(previous -> {
                updateParentSummary(previous, null);
                publishProgress(previous, syncContext(previous, scopeId));
            });
        }
        if (!isStoredChildCount(parent, parent.getSubIssuesTotal(), parent.getSubIssuesCompleted())) {
            updateParentSummary(parent, null);
        }
        publishProgress(parent, syncContext(parent, scopeId));

        log.debug(
                "Linked issue to parent: issueNumber={}, parentIssueNumber={}, repoName={}",
                subIssue.getNumber(),
                parent.getNumber(),
                sanitizeForLog(repository.getNameWithOwner()));
        return 1;
    }

    /**
     * Find an issue by ID, or create it from GraphQL data if it doesn't exist.
     * <p>
     * <b>Note:</b> Uses {@code processStub()} to create placeholder issues without
     * triggering domain events. These stubs will be hydrated with full data when
     * the regular issue sync runs.
     */
    @Nullable
    private Issue findOrCreateIssue(GHIssue graphQlIssue, Repository repo, Long scopeId, Map<Integer, Issue> stored) {
        if (graphQlIssue.getFullDatabaseId() == null) {
            return null;
        }

        long issueId = graphQlIssue.getFullDatabaseId().longValue();
        // Rows are keyed by (provider, native id), not by GitHub's id: the row is found the way the
        // issue processor re-reads it after its upsert, by repository and number.
        Issue existing = stored.get(graphQlIssue.getNumber());
        if (existing != null) return existing;

        // Issue doesn't exist - create it from GraphQL data as a stub
        log.debug(
                "Creating stub issue from sub-issue sync: issueId={}, issueNumber={}, repoName={}",
                issueId,
                graphQlIssue.getNumber(),
                sanitizeForLog(repo.getNameWithOwner()));

        GitHubIssueDTO dto = GitHubIssueDTO.fromIssue(graphQlIssue);
        if (dto == null) {
            return null;
        }

        ProcessingContext context = ProcessingContext.forSync(scopeId, repo, IdentityProviderType.GITHUB);
        Issue created = issueProcessor.processStub(dto, context);
        if (created != null) stored.put(created.getNumber(), created);
        return created;
    }

    /**
     * Find or create a parent issue from GraphQL data.
     * <p>
     * The parent may be in a different repository than the sub-issue.
     * We use the repository reference from the GraphQL data to find the repository
     * and create the issue there.
     * <p>
     * <b>Note:</b> Uses {@code processStub()} to create placeholder issues without
     * triggering domain events. These stubs will be hydrated with full data when
     * the regular issue sync runs.
     */
    @Nullable
    private Issue findOrCreateParentIssue(GHIssue parentGraphQl, Repository childRepository, Long scopeId) {
        if (parentGraphQl.getFullDatabaseId() == null) {
            return null;
        }

        long parentId = parentGraphQl.getFullDatabaseId().longValue();
        // The parent may live in another repository; it is found there by number, as the child is.
        Repository parentRepo = resolveParentRepository(parentGraphQl, childRepository);
        if (parentRepo == null) {
            log.debug(
                    "Skipped parent lookup: reason=repositoryNotFound, parentId={}, parentNumber={}",
                    parentId,
                    parentGraphQl.getNumber());
            return null;
        }
        Optional<Issue> existingOpt =
                issueRepository.findByRepositoryIdAndNumber(parentRepo.getId(), parentGraphQl.getNumber());
        if (existingOpt.isPresent()) {
            return existingOpt.get();
        }

        // Parent doesn't exist - create it from GraphQL data as a stub

        log.debug(
                "Creating stub parent issue from sub-issue sync: parentId={}, parentNumber={}, repoName={}",
                parentId,
                parentGraphQl.getNumber(),
                sanitizeForLog(parentRepo.getNameWithOwner()));

        GitHubIssueDTO dto = GitHubIssueDTO.fromIssueWithRepository(parentGraphQl);
        if (dto == null) {
            return null;
        }

        ProcessingContext context = ProcessingContext.forSync(scopeId, parentRepo, IdentityProviderType.GITHUB);
        return issueProcessor.processStub(dto, context);
    }

    /**
     * Resolve the repository for a parent issue.
     * <p>
     * The parent issue may be in a different repository. We find it by the
     * nameWithOwner from the GraphQL response on the child's provider.
     */
    @Nullable
    private Repository resolveParentRepository(GHIssue parentGraphQl, Repository childRepository) {
        String nameWithOwner = parentRepositoryPath(parentGraphQl);
        if (nameWithOwner == null) {
            return null;
        }

        return repositoryRepository
                .findByNameWithOwnerAndServerId(nameWithOwner, childRepository.getServerId())
                .orElse(null);
    }

    @Nullable
    private static String parentRepositoryPath(GHIssue parentGraphQl) {
        if (parentGraphQl.getRepository() == null) {
            return null;
        }
        String path = parentGraphQl.getRepository().getNameWithOwner();
        return path == null || path.isBlank() ? null : path;
    }

    /**
     * Process sub-issues summary for an issue.
     * <p>
     * Also implements find-or-create for the issue itself.
     */
    private void processSubIssuesSummary(
            GHIssue graphQlIssue, Repository repository, Long scopeId, Map<Integer, Issue> stored) {
        GHSubIssuesSummary summary = graphQlIssue.getSubIssuesSummary();
        if (summary == null) {
            return;
        }

        if (graphQlIssue.getFullDatabaseId() == null) {
            return;
        }

        // Find or create the issue
        Issue issue = findOrCreateIssue(graphQlIssue, repository, scopeId, stored);
        if (issue == null) {
            return;
        }

        // While no completed count is stored, reviews count the stored children. If GitHub counts the same, keep that.
        if (issue.getSubIssuesCompleted() == null
                && isStoredChildCount(issue, summary.getTotal(), summary.getCompleted())) {
            issue.setSubIssuesTotal(summary.getTotal());
            issueRepository.save(issue);
            return;
        }

        if (updateParentSummary(issue, new SubIssuesSummaryDTO(summary.getTotal(), summary.getCompleted()))) {
            publishProgress(issue, syncContext(issue, scopeId));
        }

        log.debug(
                "Updated issue sub-issues summary: issueNumber={}, completedCount={}, totalCount={}",
                issue.getNumber(),
                summary.getCompleted(),
                summary.getTotal());
    }
}
