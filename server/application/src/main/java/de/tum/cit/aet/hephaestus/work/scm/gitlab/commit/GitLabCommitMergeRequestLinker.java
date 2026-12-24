package de.tum.cit.aet.hephaestus.work.scm.gitlab.commit;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabEventInterceptor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntSupplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientException;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Links GitLab commits to their merge requests via GraphQL.
 * <p>
 * GitHub derives this mapping from GraphQL {@code Commit.associatedPullRequests}
 * inside {@code CommitMetadataEnrichmentService}. GitLab has no equivalent field
 * on the commit payload, so we invert the relation and query
 * {@code Project.mergeRequests { commitsWithoutMergeCommits { sha } }} —
 * collapsing {@code N} per-commit round trips into
 * {@code ceil(M_updated / LINK_COMMITS_PAGE_SIZE)} batched GraphQL calls.
 * <p>
 * Uses {@code updatedAfter} for incremental runs so only MRs touched since the
 * last sync are inspected; a null argument performs a full sweep (used by initial
 * workspace bootstrap).
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabCommitMergeRequestLinker {

    private final GitLabProjectAdmission admission;

    private static final Logger log = LoggerFactory.getLogger(GitLabCommitMergeRequestLinker.class);

    /** GitLab refuses more than 1000 numbers, and more numbers cost more of what it allows for one query. */
    private static final int IIDS_PER_QUERY = 100;

    private static final String LINK_COMMITS_DOCUMENT = "LinkCommitsToMergeRequests";
    private static final String GET_MR_COMMITS_DOCUMENT = "GetMergeRequestCommits";
    private static final String GET_MR_ALL_COMMITS_DOCUMENT = "GetMergeRequestAllCommits";

    private final CommitRepository commitRepository;
    private final CommitContributorRepository commitContributorRepository;
    private final UserRepository userRepository;
    private final GitLabUserService userService;
    private final ErasedScmPeople erased;
    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabSyncProperties gitLabProperties;
    private final ApplicationEventPublisher eventPublisher;
    private final GitLabRouteWrites routeWrites;
    private final TransactionTemplate transactions;
    private final ItemEventLedgerProperties ledger;

    private final Clock clock;

    public GitLabCommitMergeRequestLinker(
            CommitRepository commitRepository,
            CommitContributorRepository commitContributorRepository,
            UserRepository userRepository,
            GitLabUserService userService,
            ErasedScmPeople erased,
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabSyncProperties gitLabProperties,
            ApplicationEventPublisher eventPublisher,
            GitLabRouteWrites routeWrites,
            TransactionTemplate transactions,
            ItemEventLedgerProperties ledger,
            Clock clock,
            GitLabProjectAdmission admission) {
        this.clock = clock;
        this.admission = admission;
        this.commitRepository = commitRepository;
        this.commitContributorRepository = commitContributorRepository;
        this.userRepository = userRepository;
        this.userService = userService;
        this.erased = erased;
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.gitLabProperties = gitLabProperties;
        this.eventPublisher = eventPublisher;
        this.routeWrites = routeWrites;
        this.transactions = transactions;
        this.ledger = ledger;
    }

    /**
     * Runs {@code write}; for a delivery on a connection route only while the connection is still active, held so for
     * the write's transaction. The GitLab reads before it stay outside that transaction.
     */
    private int whileActive(GitLabProjectAdmission.ProjectRead read, IntSupplier write) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var route = GitLabEventInterceptor.current();
            if (route.isPresent() && !routeWrites.holdActive(route.get())) return 0;
            if (!admission.hold(read)) return 0;
            return write.getAsInt();
        }));
    }

    /**
     * Reads again each merge request updated before {@code readFrom} whose commits need an author: those that are open,
     * and the others for as long as an event of them can wait. A person can add an address to their GitLab account
     * without any update of the merge request, and a review waits for that link.
     */
    public SyncResult linkUnlinkedAuthors(
            Long scopeId, Repository repository, OffsetDateTime readFrom, GitLabProjectAdmission.ProjectRead read) {
        var iids = commitRepository.findMergeRequestsWithUnlinkedAuthors(
                repository.getId(), clock.instant().minus(ledger.pendingLapseAfter()), readFrom.toInstant());
        var linked = SyncResult.completed(0);
        for (int start = 0; start < iids.size(); start += IIDS_PER_QUERY) {
            var part = iids.subList(start, Math.min(iids.size(), start + IIDS_PER_QUERY));
            linked = SyncResult.merge(linked, linkCommits(scopeId, repository, null, part, read));
            if (linked.isAborted()) return linked;
        }
        return linked;
    }

    /**
     * Links commits to their merge requests for every MR updated after
     * {@code updatedAfter} (or all MRs if {@code null}).
     *
     * @param scopeId       workspace scope whose access token is used
     * @param repository    repository to link commits in
     * @param updatedAfter  only consider MRs updated after this instant; null for a full sweep
     * @return sync result with the number of (commit, MR) pairs inserted; completed with warnings when a merge request
     *     was skipped, so that a caller can read it again
     */
    public SyncResult linkCommits(Long scopeId, Repository repository, @Nullable OffsetDateTime updatedAfter) {
        return admission
                .capture(scopeId, repository)
                .map(read -> linkCommits(scopeId, repository, updatedAfter, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult linkCommits(
            Long scopeId,
            Repository repository,
            @Nullable OffsetDateTime updatedAfter,
            GitLabProjectAdmission.ProjectRead read) {
        return linkCommits(scopeId, repository, updatedAfter, null, read);
    }

    /** @param iids reads only these merge requests; null for all */
    private SyncResult linkCommits(
            Long scopeId,
            Repository repository,
            @Nullable OffsetDateTime updatedAfter,
            @Nullable List<String> iids,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");
        long repositoryId = repository.getId();
        Long providerId = Objects.requireNonNull(repository.getProviderId());

        log.info(
                "Starting commit→MR linking: scopeId={}, projectPath={}, updatedAfter={}",
                scopeId,
                safeProjectPath,
                updatedAfter);

        int totalLinks = 0;
        int mrsProcessed = 0;
        String cursor = null;
        String previousCursor = null;
        int page = 0;
        boolean rateLimitAborted = false;
        boolean errorAborted = false;
        boolean skipped = false;

        // Harvested during the sweep: (author native ID -> set of emails) captured from GitLab's
        // server-side author resolution. Any commit whose `author` is non-null teaches
        // us that `authorEmail` belongs to that GitLab user.
        Map<Long, Set<String>> authorEmails = new HashMap<>();

        try {
            HttpGraphQlClient client =
                    graphQlClientProvider.forScope(scopeId, gitLabProperties.extendedGraphqlTimeout());
            do {
                if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                    log.warn("Reached max pagination pages: scopeId={}, projectPath={}", scopeId, safeProjectPath);
                    break;
                }

                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("commit→MR linker interrupted: scopeId={}, projectPath={}", scopeId, safeProjectPath);
                    rateLimitAborted = true;
                    break;
                }

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = GitLabSyncConstants.adaptPageSize(GitLabSyncConstants.LINK_COMMITS_PAGE_SIZE, remaining);

                var pageRead = admission.renewed(read);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(LINK_COMMITS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iids", iids)
                        .variable("first", pageSize)
                        .variable("after", cursor)
                        .variable("updatedAfter", updatedAfter != null ? updatedAfter.toString() : null));

                var handleResult = responseHandler.handle(response, "commit→MR link for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    errorAborted = true;
                    break;
                }

                @SuppressWarnings({"unchecked", "rawtypes"})
                List<Map<String, Object>> nodes = (List) Objects.requireNonNull(response)
                        .field("project.mergeRequests.nodes")
                        .toEntityList(Map.class);

                if (nodes == null || nodes.isEmpty()) break;

                for (Map<String, Object> mrNode : nodes) {
                    Integer iid = extractIid(mrNode);
                    if (iid == null || !(mrNode.get("id") instanceof String globalId)) continue;

                    try {
                        long nativeId = GitLabSyncConstants.extractNumericId(globalId);
                        List<CommitNode> commitNodes = extractCommitNodes(mrNode);
                        if (hasMoreCommits(mrNode)) {
                            List<CommitNode> tail = fetchRemainingCommits(
                                    scopeId,
                                    projectPath,
                                    iid,
                                    globalId,
                                    extractNestedEndCursor(mrNode),
                                    safeProjectPath + "!" + iid);
                            if (tail == null) {
                                // Incomplete pagination cannot establish all commit links.
                                skipped = true;
                                continue;
                            }
                            commitNodes.addAll(tail);
                        }

                        List<String> shas = new ArrayList<>(commitNodes.size());
                        for (CommitNode node : commitNodes) {
                            shas.add(node.sha());
                        }
                        int inserted = 0;
                        if (!shas.isEmpty()) {
                            inserted = whileActive(
                                    pageRead,
                                    () -> commitRepository.linkPullRequestToCommits(repositoryId, nativeId, shas));
                            totalLinks += inserted;
                        }

                        // Fallback path: when the primary connection
                        // (commitsWithoutMergeCommits) produced no links and the MR is
                        // in a terminal state (merged/closed), try the unfiltered
                        // MergeRequest.commits connection. This recovers links for MRs
                        // that only have a merge commit, and for squashed MRs where
                        // the squash commit is the only association.
                        // A second read of known merge requests asks only for authors.
                        if (inserted == 0 && iids == null && isTerminalState(mrNode)) {
                            List<CommitNode> fallbackNodes = fetchAllCommitsFallback(
                                    scopeId, projectPath, iid, globalId, safeProjectPath + "!" + iid);
                            if (fallbackNodes == null) skipped = true;
                            if (fallbackNodes != null && !fallbackNodes.isEmpty()) {
                                List<String> fallbackShas = new ArrayList<>(fallbackNodes.size());
                                for (CommitNode node : fallbackNodes) {
                                    fallbackShas.add(node.sha());
                                }
                                int fallbackInserted = whileActive(
                                        pageRead,
                                        () -> commitRepository.linkPullRequestToCommits(
                                                repositoryId, nativeId, fallbackShas));
                                totalLinks += fallbackInserted;
                                if (fallbackInserted == 0) {
                                    log.debug(
                                            "Fallback produced no link rows; referenced SHAs not yet in git_commit: projectPath={}, iid={}, shaCount={}",
                                            safeProjectPath,
                                            iid,
                                            fallbackShas.size());
                                }
                                harvestAuthorEmails(fallbackNodes, authorEmails);
                            }
                        }

                        harvestAuthorEmails(commitNodes, authorEmails);
                        mrsProcessed++;
                    } catch (DataAccessException
                            | TransactionException
                            | ClassCastException
                            | IllegalArgumentException
                            | IllegalStateException e) {
                        skipped = true;
                        log.warn(
                                "Failed to link commits for MR: projectPath={}, iid={}, error={}",
                                safeProjectPath,
                                iid,
                                e.getClass().getSimpleName());
                    }
                }

                GitLabPageInfo pageInfo = Objects.requireNonNull(response)
                        .field("project.mergeRequests.pageInfo")
                        .toEntity(GitLabPageInfo.class);

                if (pageInfo == null || !pageInfo.hasNextPage()) break;
                cursor = pageInfo.endCursor();
                if (cursor == null) {
                    log.warn(
                            "Pagination cursor is null despite hasNextPage=true: projectPath={}, page={}",
                            safeProjectPath,
                            page);
                    break;
                }
                if (responseHandler.isPaginationLoop(
                        cursor, previousCursor, "commit→MR link for " + safeProjectPath, log)) {
                    errorAborted = true;
                    break;
                }
                previousCursor = cursor;
                page++;

                try {
                    Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    rateLimitAborted = true;
                    break;
                }
            } while (true);
        } catch (GraphQlClientException
                | ProviderReply.ThrottleException
                | CredentialUnreadableException
                | EncryptionException
                | DataAccessException
                | TransactionException
                | ClassCastException
                | IllegalArgumentException
                | IllegalStateException e) {
            log.error("commit→MR linker failed: scopeId={}, projectPath={}", scopeId, safeProjectPath, e);
            errorAborted = true;
        }

        // An author of a page that a renewal refused is stored too: this write only fills an author that is missing.
        // The token that reads the missing authors below also authorizes the write.
        var authorsRead = admission.renewed(read);
        Map<Long, GitLabUserLookup> reported = Map.of();
        if (!errorAborted && !rateLimitAborted) {
            try {
                reported = userService.fetchCanonicalUsers(scopeId, withoutRow(authorEmails.keySet(), providerId));
            } catch (GraphQlClientException
                    | GitLabSyncException
                    | ProviderReply.ThrottleException
                    | CredentialUnreadableException
                    | EncryptionException e) {
                log.error("Commit author read failed: scopeId={}, projectPath={}", scopeId, safeProjectPath, e);
                errorAborted = true;
            }
        }
        var missingAuthors = reported;
        int attributed = whileActive(
                authorsRead,
                () -> reconcileCommitContributorUsers(
                        authorEmails, missingAuthors, providerId, scopeId, repository, safeProjectPath));

        SyncResult result;
        if (!admission.current(read)) return SyncResult.completed(0);
        if (errorAborted) {
            result = SyncResult.abortedError(totalLinks);
        } else if (rateLimitAborted) {
            result = SyncResult.abortedRateLimit(totalLinks);
        } else if (skipped) {
            result = SyncResult.completedWithWarnings(totalLinks);
        } else {
            result = SyncResult.completed(totalLinks);
        }

        log.info(
                "Completed commit→MR linking: scopeId={}, projectPath={}, status={}, mrsProcessed={}, linksInserted={}, attributedContributorRows={}",
                scopeId,
                safeProjectPath,
                result.status(),
                mrsProcessed,
                totalLinks,
                attributed);

        return result;
    }

    // Node extraction helpers

    @Nullable
    private static Integer extractIid(Map<String, Object> mrNode) {
        Object iid = mrNode.get("iid");
        if (iid == null) return null;
        try {
            return iid instanceof Number n ? n.intValue() : Integer.parseInt(iid.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<CommitNode> extractCommitNodes(Map<String, Object> mrNode) {
        Map<String, Object> commitsMap = (Map<String, Object>) mrNode.get("commitsWithoutMergeCommits");
        if (commitsMap == null) return new ArrayList<>();
        List<Map<String, Object>> commitNodes = (List<Map<String, Object>>) commitsMap.get("nodes");
        if (commitNodes == null || commitNodes.isEmpty()) return new ArrayList<>();
        List<CommitNode> result = new ArrayList<>(commitNodes.size());
        for (Map<String, Object> node : commitNodes) {
            CommitNode parsed = toCommitNode(node);
            if (parsed != null) result.add(parsed);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static CommitNode toCommitNode(Map<String, Object> node) {
        Object sha = node.get("sha");
        if (!(sha instanceof String s) || s.isBlank()) return null;
        String authorEmail = node.get("authorEmail") instanceof String e ? e : null;
        Long authorNativeId = null;
        Object authorField = node.get("author");
        if (authorField instanceof Map<?, ?> authorMap
                && ((Map<String, Object>) authorMap).get("id") instanceof String globalId) {
            try {
                authorNativeId = GitLabSyncConstants.extractNumericId(globalId);
            } catch (IllegalArgumentException unreadable) {
                // An author GitLab names unreadably teaches nothing: the commit stays unlinked.
            }
        }
        return new CommitNode(s, authorEmail, authorNativeId);
    }

    @SuppressWarnings("unchecked")
    private static boolean hasMoreCommits(Map<String, Object> mrNode) {
        Map<String, Object> commitsMap = (Map<String, Object>) mrNode.get("commitsWithoutMergeCommits");
        if (commitsMap == null) return false;
        Map<String, Object> pageInfo = (Map<String, Object>) commitsMap.get("pageInfo");
        return pageInfo != null && Boolean.TRUE.equals(pageInfo.get("hasNextPage"));
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static String extractNestedEndCursor(Map<String, Object> mrNode) {
        Map<String, Object> commitsMap = (Map<String, Object>) mrNode.get("commitsWithoutMergeCommits");
        if (commitsMap == null) return null;
        Map<String, Object> pageInfo = (Map<String, Object>) commitsMap.get("pageInfo");
        if (pageInfo == null) return null;
        return (String) pageInfo.get("endCursor");
    }

    /**
     * Returns {@code true} when the MR node's GitLab state is a terminal state —
     * {@code merged} or {@code closed}. Only terminal MRs are eligible for the
     * unfiltered commits fallback: open MRs routinely appear with zero commits
     * during the push → sync race window and must not trigger a fallback round trip.
     */
    private static boolean isTerminalState(Map<String, Object> mrNode) {
        Object state = mrNode.get("state");
        if (!(state instanceof String s)) return false;
        String normalised = s.toLowerCase(Locale.ROOT);
        return "merged".equals(normalised) || "closed".equals(normalised);
    }

    /**
     * Fetches commits for a merge request via the unfiltered
     * {@code MergeRequest.commits} connection (including merge commits).
     * <p>
     * Used as a fallback when the primary
     * {@code commitsWithoutMergeCommits} path produced no link rows for a
     * terminal-state MR — typical for squash-merged MRs whose only association
     * is the squash commit itself. Returns an empty list when the MR has no
     * commits; returns {@code null} only if the query failed such that the
     * fallback must be skipped.
     */
    @SuppressWarnings("unchecked")
    @Nullable
    private List<CommitNode> fetchAllCommitsFallback(
            Long scopeId, String projectPath, int iid, String globalId, String context) {
        List<CommitNode> collected = new ArrayList<>();
        String cursor = null;
        String previousCursor = null;
        int page = 0;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (page < GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_MR_ALL_COMMITS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", Integer.toString(iid))
                        .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "fallback MR commits for " + context, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    return null;
                }

                List<Map<String, Object>> mrNodes =
                        (List<Map<String, Object>>) (List<?>) Objects.requireNonNull(response)
                                .field("project.mergeRequests.nodes")
                                .toEntityList(Map.class);

                if (mrNodes == null
                        || mrNodes.isEmpty()
                        || !globalId.equals(mrNodes.get(0).get("id"))) return null;

                Map<String, Object> commitsMap =
                        (Map<String, Object>) mrNodes.get(0).get("commits");
                if (commitsMap == null) break;

                List<Map<String, Object>> commitNodes = (List<Map<String, Object>>) commitsMap.get("nodes");
                if (commitNodes != null) {
                    for (Map<String, Object> node : commitNodes) {
                        CommitNode parsed = toCommitNode(node);
                        if (parsed != null) collected.add(parsed);
                    }
                }

                Map<String, Object> pageInfo = (Map<String, Object>) commitsMap.get("pageInfo");
                if (pageInfo == null || !Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) break;
                cursor = (String) pageInfo.get("endCursor");
                if (responseHandler.isPaginationLoop(
                        cursor, previousCursor, "fallback MR commits for " + context, log)) {
                    return collected;
                }
                previousCursor = cursor;
                page++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn(
                    "Fallback MR commits fetch failed: context={}, error={}",
                    context,
                    e.getClass().getSimpleName());
            return null;
        }

        return collected;
    }

    // Follow-up pagination for MRs with >100 commits

    /**
     * Fetches commit SHAs beyond the first nested page (100 commits) for a single MR.
     * Returns {@code null} if pagination could not complete — caller must then skip
     * the MR rather than persist a partial link set.
     */
    @SuppressWarnings("unchecked")
    @Nullable
    private List<CommitNode> fetchRemainingCommits(
            Long scopeId, String projectPath, int iid, String globalId, @Nullable String afterCursor, String context) {
        if (afterCursor == null) return new ArrayList<>();

        List<CommitNode> remaining = new ArrayList<>();
        String cursor = afterCursor;
        String previousNestedCursor = null;
        int page = 0;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (cursor != null && page < GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_MR_COMMITS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", Integer.toString(iid))
                        .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "remaining MR commits for " + context, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    return null;
                }

                List<Map<String, Object>> mrNodes =
                        (List<Map<String, Object>>) (List<?>) Objects.requireNonNull(response)
                                .field("project.mergeRequests.nodes")
                                .toEntityList(Map.class);

                if (mrNodes == null
                        || mrNodes.isEmpty()
                        || !globalId.equals(mrNodes.get(0).get("id"))) return null;

                Map<String, Object> commitsMap =
                        (Map<String, Object>) mrNodes.get(0).get("commitsWithoutMergeCommits");
                if (commitsMap == null) break;

                List<Map<String, Object>> commitNodes = (List<Map<String, Object>>) commitsMap.get("nodes");
                if (commitNodes == null || commitNodes.isEmpty()) break;

                for (Map<String, Object> node : commitNodes) {
                    CommitNode parsed = toCommitNode(node);
                    if (parsed != null) remaining.add(parsed);
                }

                Map<String, Object> pageInfo = (Map<String, Object>) commitsMap.get("pageInfo");
                if (pageInfo == null || !Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) break;
                cursor = (String) pageInfo.get("endCursor");
                if (responseHandler.isPaginationLoop(
                        cursor, previousNestedCursor, "remaining MR commits for " + context, log)) {
                    return null;
                }
                previousNestedCursor = cursor;
                page++;

                Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("Error during nested commit pagination, aborting MR link: context={}", context, e);
            return null;
        }

        if (!remaining.isEmpty()) {
            log.info("Fetched {} additional commits via follow-up pagination: context={}", remaining.size(), context);
        }

        return remaining;
    }

    // Author attribution harvest + backfill

    /**
     * Collects the {@code (author ID, email)} pairs that GitLab itself resolved: a commit whose GraphQL {@code author}
     * is non-null. A commit with no author stays unlinked. Its email is whatever its author typed, so sharing a merge
     * request with a resolved commit says nothing about who wrote it. The author is kept by native ID, not by login: a
     * login can move to another person, and an erased person's row holds a tombstone instead (#6185).
     */
    private static void harvestAuthorEmails(List<CommitNode> commitNodes, Map<Long, Set<String>> sink) {
        for (CommitNode node : commitNodes) {
            String email = node.authorEmail();
            Long author = node.authorNativeId();
            if (email == null || email.isBlank() || author == null) continue;
            sink.computeIfAbsent(author, k -> new HashSet<>()).add(email.toLowerCase(Locale.ROOT));
        }
    }

    /** The authors whom GitLab named and no row holds. An erased person is not asked for again (#6189). */
    private List<Long> withoutRow(Set<Long> authors, long providerId) {
        return authors.stream()
                .filter(author -> !erased.erased(providerId, author)
                        && userRepository
                                .findByNativeIdAndProviderId(author, providerId)
                                .isEmpty())
                .toList();
    }

    /**
     * Resolves each harvested {@code (author ID → email)} pair to a local {@code User}
     * row and backfills {@code commit_contributor.user_id} and the denormalized
     * {@code git_commit.author_id} and {@code git_commit.committer_id} columns, all scoped to
     * this repository, so that commit-centric queries (activity feeds) see the attributed user. An author without a row
     * gets one from {@code reported}, for example a former member of the group.
     */
    private int reconcileCommitContributorUsers(
            Map<Long, Set<String>> authorEmails,
            Map<Long, GitLabUserLookup> reported,
            long providerId,
            Long scopeId,
            Repository repository,
            String safeProjectPath) {
        if (authorEmails.isEmpty()) return 0;
        long repositoryId = repository.getId();

        int contributorRowsUpdated = 0;
        int commitAuthorRowsUpdated = 0;
        int commitCommitterRowsUpdated = 0;
        int userEmailsBackfilled = 0;
        for (Map.Entry<Long, Set<String>> entry : authorEmails.entrySet()) {
            long author = entry.getKey();
            Set<String> emails = entry.getValue();
            if (emails == null || emails.isEmpty()) continue;
            // An erased person is linked to no commit again, and their row keeps no email (#6185, #6189).
            if (erased.erased(providerId, author)) continue;

            Optional<User> user = userRepository
                    .findByNativeIdAndProviderId(author, providerId)
                    .or(() -> Optional.ofNullable(reported.get(author))
                            .map(lookup -> userService.findOrCreateUser(lookup, providerId)));
            Long userId = user.map(User::getId).orElse(null);
            if (userId == null) continue;

            for (String email : emails) {
                contributorRowsUpdated +=
                        commitContributorRepository.backfillUserIdByEmail(email, repositoryId, userId);
                commitAuthorRowsUpdated += commitRepository.bulkUpdateAuthorIdByEmail(email, repositoryId, userId);
                commitCommitterRowsUpdated +=
                        commitRepository.bulkUpdateCommitterIdByEmail(email, repositoryId, userId);
            }

            // Enrich user.email when it is currently null, from emails GitLab itself resolved to
            // this account. We only set an email when a single candidate wins the best-email
            // selection so the column stays deterministic across sync runs.
            if (user.isPresent() && user.get().getEmail() == null) {
                String bestEmail = selectBestEmail(emails);
                if (bestEmail != null) {
                    if (userRepository
                            .backfillEmailIfNull(author, providerId, bestEmail)
                            .orElse(false)) {
                        userEmailsBackfilled++;
                    }
                }
            }
        }

        // ItemEventDefinition downstream consumers (the activity ledger) that commit author
        // identities
        // for this repository have been reconciled. The activity module listens for this
        // event and backfills COMMIT_CREATED rows whose actor_id was NULL at ingest time.
        if (commitAuthorRowsUpdated > 0) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommitAuthorsReconciled(
                    repositoryId,
                    EventContext.forSync(
                            scopeId,
                            Objects.requireNonNull(RepositoryRef.from(repository)),
                            IdentityProviderType.GITLAB,
                            clock.instant())));
        }

        if (contributorRowsUpdated > 0
                || commitAuthorRowsUpdated > 0
                || commitCommitterRowsUpdated > 0
                || userEmailsBackfilled > 0) {
            log.info(
                    "Backfilled attribution via GitLab author resolution: projectPath={}, contributorRows={}, commitAuthorRows={}, commitCommitterRows={}, userEmailRows={}, authors={}",
                    safeProjectPath,
                    contributorRowsUpdated,
                    commitAuthorRowsUpdated,
                    commitCommitterRowsUpdated,
                    userEmailsBackfilled,
                    authorEmails.size());
        }

        return contributorRowsUpdated;
    }

    /**
     * Picks a stable, human-readable email from the harvested set. Autogenerated
     * GitLab/GitHub {@code *.noreply.*} addresses are deprioritised because they
     * defeat downstream identity matching; everything else is sorted alphabetically
     * so repeated sync runs pick the same winner.
     */
    @Nullable
    private static String selectBestEmail(Set<String> emails) {
        String fallback = null;
        String best = null;
        for (String email : emails) {
            if (email == null || email.isBlank()) continue;
            String normalized = email.trim().toLowerCase(Locale.ROOT);
            boolean isNoreply = normalized.contains(".noreply.") || normalized.endsWith("@noreply.gitlab.com");
            if (isNoreply) {
                if (fallback == null || normalized.compareTo(fallback) < 0) {
                    fallback = normalized;
                }
                continue;
            }
            if (best == null || normalized.compareTo(best) < 0) {
                best = normalized;
            }
        }
        return best != null ? best : fallback;
    }

    /**
     * Minimal view over a {@code commitsWithoutMergeCommits} node: the SHA used
     * for MR linking plus the author fields that feed the attribution harvest.
     */
    private record CommitNode(
            String sha,
            @Nullable String authorEmail,
            @Nullable Long authorNativeId) {}
}
