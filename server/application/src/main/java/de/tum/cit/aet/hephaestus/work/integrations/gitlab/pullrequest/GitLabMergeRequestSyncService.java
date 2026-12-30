package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabRetryPage;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.RefusedReviewRetry;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.backfill.BackfillBatchResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Service for syncing GitLab merge requests via GraphQL API.
 * <p>
 * Implements cursor-based pagination with {@code updatedAfter} for incremental sync.
 * Per-MR error handling ensures one bad MR doesn't abort the entire sync.
 * <p>
 * Nested collections (labels, assignees, reviewers, approvedBy) are fetched with
 * overflow detection via {@code count} fields and follow-up pagination.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabMergeRequestSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabMergeRequestSyncService.class);

    /** Reads the provider total without fetching merge request history. */
    public int countMergeRequests(long workspaceId, String fullPath) {
        try {
            graphQlClientProvider.waitIfRateLimitLow(workspaceId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Provider coverage check interrupted", e);
        }
        var response = ScmGraphQlRead.execute(graphQlClientProvider
                .forScope(workspaceId, gitLabProperties.graphqlTimeout())
                .documentName("GetProjectMergeRequestNumbers")
                .variable("fullPath", fullPath)
                .variable("first", 1));
        if (response == null || !response.isValid())
            throw new IllegalStateException("Provider coverage check returned no valid response");
        var count = response.field("project.mergeRequests.count").toEntity(Integer.class);
        if (count == null) throw new IllegalStateException("Provider coverage check returned no merge request count");
        return count;
    }

    private static final String GET_PROJECT_MRS_DOCUMENT = "GetProjectMergeRequests";
    private static final String GET_PROJECT_MRS_HISTORICAL_DOCUMENT = "GetProjectMergeRequestsHistorical";
    private static final String GET_MR_APPROVALS_DOCUMENT = "GetMergeRequestApprovals";
    private static final String GET_MR_REVIEWERS_DOCUMENT = "GetMergeRequestReviewers";
    private static final String GET_MR_LABELS_DOCUMENT = "GetMergeRequestLabels";
    private static final String GET_MR_ASSIGNEES_DOCUMENT = "GetMergeRequestAssignees";

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabMergeRequestProcessor mergeRequestProcessor;
    private final GitLabDiscussionSyncService discussionSyncService;
    private final GitLabClosingIssueClient closingIssueClient;
    private final GitLabApprovalClient approvalClient;
    private final GitLabSyncProperties gitLabProperties;
    private final GitLabProjectAdmission admission;
    private final GitLabReadProgress progress;

    public GitLabMergeRequestSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabMergeRequestProcessor mergeRequestProcessor,
            GitLabDiscussionSyncService discussionSyncService,
            GitLabClosingIssueClient closingIssueClient,
            GitLabSyncProperties gitLabProperties,
            GitLabApprovalClient approvalClient,
            GitLabProjectAdmission admission,
            GitLabReadProgress progress) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.mergeRequestProcessor = mergeRequestProcessor;
        this.discussionSyncService = discussionSyncService;
        this.closingIssueClient = closingIssueClient;
        this.gitLabProperties = gitLabProperties;
        this.approvalClient = approvalClient;
        this.admission = admission;
        this.progress = progress;
    }

    public SyncResult syncMergeRequests(Long scopeId, Repository repository, @Nullable OffsetDateTime updatedAfter) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncMergeRequests(scopeId, repository, updatedAfter, null, read)
                        .result())
                .orElseGet(() -> SyncResult.completed(0));
    }

    /**
     * Syncs the merge requests updated after {@code updatedAfter}, newest first. A list longer than one run reads
     * stops at the page cap; the result then carries the cursor where the next run resumes it.
     *
     * @param window the cursor and start of the open window, or null to start at the newest merge request
     */
    public RecentSyncResult syncMergeRequests(
            Long scopeId,
            Repository repository,
            @Nullable OffsetDateTime updatedAfter,
            @Nullable RecentWindow window,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");

        log.info(
                "Starting merge request sync: scopeId={}, projectPath={}, updatedAfter={}",
                scopeId,
                safeProjectPath,
                updatedAfter);

        Instant runStart = progress.databaseTime();
        int totalSynced = 0;
        int totalSkipped = 0;
        String cursor = window == null ? null : window.resumeCursor();
        String previousCursor = null;
        int page = 0;
        boolean rateLimitAborted = false;
        boolean errorAborted = false;
        boolean retryFailed = false;
        boolean capped = false;
        int reportedTotalCount = -1;

        try {
            HttpGraphQlClient client =
                    graphQlClientProvider.forScope(scopeId, gitLabProperties.extendedGraphqlTimeout());
            var retries = new GitLabRetryPage(progress, SyncCursorKind.PULL_REQUEST);
            boolean firstRead = true;
            do {
                if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                    log.warn("Reached max pagination pages: scopeId={}, projectPath={}", scopeId, safeProjectPath);
                    capped = true;
                    break;
                }

                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("MR sync interrupted: scopeId={}, projectPath={}", scopeId, safeProjectPath);
                    rateLimitAborted = true;
                    break;
                }

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize =
                        GitLabSyncConstants.adaptPageSize(GitLabSyncConstants.MERGE_REQUEST_SYNC_PAGE_SIZE, remaining);

                var pageRead = admission.renewed(read);
                List<String> numbers = firstRead ? retries.oldest(pageRead, pageSize) : List.of();
                firstRead = false;
                boolean retry = !numbers.isEmpty();

                Instant fetchedAt = Instant.now();
                ClientGraphQlResponse response;
                try {
                    response = ScmGraphQlRead.execute(client.documentName(GET_PROJECT_MRS_DOCUMENT)
                            .variable("fullPath", projectPath)
                            .variable("first", pageSize)
                            .variable("iids", retry ? numbers : null)
                            .variable("after", retry ? null : cursor)
                            .variable("updatedAfter", !retry && updatedAfter != null ? updatedAfter.toString() : null));
                } catch (ConnectionEndedException
                        | SyncRunLostException
                        | ProviderReply.ThrottleException
                        | ConcurrencyFailureException stop) {
                    throw stop;
                } catch (RuntimeException failure) {
                    if (!retry || Thread.currentThread().isInterrupted()) throw failure;
                    log.warn(
                            "Could not read the previous failures: projectPath={}, error={}",
                            safeProjectPath,
                            failure.getClass().getSimpleName());
                    continue;
                }

                var handleResult = responseHandler.handle(response, "merge requests for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT
                        || !retries.accept(Objects.requireNonNull(response), pageRead, numbers, responseHandler)) {
                    if (retry) continue;
                    errorAborted = true;
                    break;
                }

                if (!retry && page == 0) {
                    try {
                        Object countField = Objects.requireNonNull(response)
                                .field("project.mergeRequests.count")
                                .getValue();
                        if (countField instanceof Number number) {
                            reportedTotalCount = number.intValue();
                            log.info(
                                    "MR connection reports count={}, projectPath={}",
                                    reportedTotalCount,
                                    safeProjectPath);
                        }
                    } catch (Exception e) {
                        log.debug("Could not extract MR count: projectPath={}", safeProjectPath);
                    }
                }

                // The nodes as GitLab sent them: decoding them into maps again would drop an explicit
                // "headPipeline": null. A listing that is not a list of objects applies none of its nodes.
                var nodesField = Objects.requireNonNull(response).field("project.mergeRequests.nodes");
                Object listed = nodesField.getValue();
                if (listed == null && nodesField.getErrors().isEmpty()) break;
                if (!(listed instanceof List<?> mergeRequests)
                        || !mergeRequests.stream().allMatch(node -> node instanceof Map<?, ?>)) {
                    throw new GitLabSyncException("Unreadable merge request nodes");
                }
                List<Map<String, Object>> nodes = Objects.requireNonNull(nodesField.getValue());

                if (!retry && nodes.isEmpty()) break;

                for (int index = 0; index < nodes.size(); index++) {
                    Map<String, Object> mrNode = nodes.get(index);
                    try {
                        if (processMrNode(
                                        Objects.requireNonNull(response),
                                        "project.mergeRequests.nodes[" + index + "]",
                                        mrNode,
                                        repository,
                                        scopeId,
                                        fetchedAt,
                                        pageRead)
                                != null) {
                            retries.stored(mrNode);
                            totalSynced++;
                        } else {
                            totalSkipped++;
                        }
                    } catch (ConcurrencyFailureException | SyncRunLostException conflict) {
                        throw conflict;
                    } catch (Exception e) {
                        if (Thread.currentThread().isInterrupted()) throw e;
                        if (e instanceof RefusedReviewRetry.Failed) retryFailed = true;
                        else retries.failed(pageRead, mrNode);
                        if (RefusedReviewRetry.refused(e)) {
                            log.atWarn()
                                    .addKeyValue("event.name", "integration.mirror.write.refused")
                                    .addKeyValue("error.type", "erased_reviewer")
                                    .addKeyValue("workspace.id", scopeId)
                                    .addKeyValue("repository.id", repository.getId())
                                    .addKeyValue("merge_request.number", String.valueOf(mrNode.get("iid")))
                                    .log("Merge request sync refused the review of an erased reviewer");
                        } else {
                            log.warn(
                                    "GitLab merge request write failed: projectPath={}, mrIid={}, failure={}",
                                    safeProjectPath,
                                    mrNode.get("iid"),
                                    e.getClass().getSimpleName());
                        }
                        totalSkipped++;
                    }
                }

                retries.finishPage(pageRead);
                if (retry) continue;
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
                        cursor, previousCursor, "merge requests for " + safeProjectPath, log)) {
                    errorAborted = true;
                    break;
                }
                if (!retryFailed)
                    progress.checkpoint(
                            read,
                            SyncCursorKind.PULL_REQUEST,
                            new RecentWindow(cursor, window == null ? runStart : window.startedAt()));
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
        } catch (ConnectionEndedException | SyncRunLostException stop) {
            throw stop;
        } catch (ConcurrencyFailureException conflict) {
            log.atWarn()
                    .addKeyValue("event.name", "integration.mirror.write.conflict")
                    .addKeyValue("error.type", conflict.getClass().getName())
                    .addKeyValue("workspace.id", scopeId)
                    .log("Mirror write conflicts with another transaction");
            errorAborted = true;
        } catch (ProviderReply.ThrottleException throttle) {
            rateLimitAborted = true;
        } catch (Exception e) {
            log.error("MR sync failed: scopeId={}, projectPath={}", scopeId, safeProjectPath, e);
            errorAborted = true;
        }

        if (reportedTotalCount >= 0 && totalSynced + totalSkipped < reportedTotalCount) {
            log.warn(
                    "MR connection overflow detected: projectPath={}, synced={}, reportedCount={}",
                    safeProjectPath,
                    totalSynced,
                    reportedTotalCount);
        }

        SyncResult result;
        String resumeAt = null;
        if (Thread.currentThread().isInterrupted())
            return new RecentSyncResult(SyncResult.abortedError(totalSynced), null);
        if (!admission.current(read)) return new RecentSyncResult(SyncResult.completed(0), null);
        boolean unfinishedDiscussion = discussionSyncService.hasUnfinishedReadSince(scopeId, repository, runStart);
        if (errorAborted) {
            result = SyncResult.abortedError(totalSynced);
        } else if (rateLimitAborted) {
            result = SyncResult.abortedRateLimit(totalSynced);
        } else if (retryFailed) {
            // Not complete, and no cursor, also for a capped list: either would let the watermark pass a merge request
            // or a discussion that this pass did not store.
            result = SyncResult.abortedError(totalSynced);
        } else if (capped) {
            // Not complete: the watermark must not move past the merge requests this pass did not reach. A merge
            // request whose discussion was read in part stays marked partial on its own row, so the window resumes.
            result = SyncResult.abortedError(totalSynced);
            resumeAt = cursor;
        } else if (unfinishedDiscussion) {
            result = SyncResult.completedWithWarnings(totalSynced);
        } else {
            result = SyncResult.completed(totalSynced);
        }

        log.info(
                "Completed MR sync: scopeId={}, projectPath={}, status={}, totalSynced={}, reportedCount={}",
                scopeId,
                safeProjectPath,
                result.status(),
                totalSynced,
                reportedTotalCount);

        return new RecentSyncResult(result, resumeAt);
    }

    private record ScalarFields(
            @Nullable String globalId,
            @Nullable String iid,
            @Nullable String title,
            @Nullable String description,
            @Nullable String state,
            boolean draft,
            @Nullable Boolean mergeable,
            @Nullable String detailedMergeStatus,
            @Nullable Boolean approved,
            @Nullable String webUrl,
            @Nullable String createdAt,
            @Nullable String updatedAt,
            @Nullable String closedAt,
            @Nullable String mergedAt,
            @Nullable Integer commitCount,
            @Nullable Integer userNotesCount,
            @Nullable Boolean discussionLocked,
            @Nullable String sourceBranch,
            @Nullable String targetBranch,
            @Nullable String diffHeadSha,
            @Nullable String baseSha,
            @Nullable String mergeCommitSha) {}

    private record DiffStats(
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer fileCount) {
        static final DiffStats UNKNOWN = new DiffStats(null, null, null);
    }

    private record UserFields(
            @Nullable String globalId,
            @Nullable String username,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String webUrl,
            @Nullable String publicEmail,
            @Nullable Boolean bot) {
        static final UserFields EMPTY = new UserFields(null, null, null, null, null, null, null);
    }

    /**
     * Backfills historical merge requests using {@code CREATED_DESC} ordering.
     * Fetches pages until {@code maxItems} or {@link GitLabSyncConstants#BACKFILL_MAX_PAGES_PER_BATCH} is
     * reached or no page remains. A merge request that cannot be stored is counted as skipped, with the
     * cursor of its page.
     *
     * @param scopeId    workspace scope ID
     * @param repository the repository to backfill
     * @param cursor     pagination cursor from a previous batch (null for first batch)
     * @param maxItems   max items to process in this batch
     * @return backfill batch result with IID range and next cursor
     */
    public BackfillBatchResult backfillMergeRequests(
            Long scopeId, Repository repository, @Nullable String cursor, int maxItems) {
        return admission
                .capture(scopeId, repository)
                .map(read -> backfillMergeRequests(scopeId, repository, cursor, maxItems, read))
                .orElseGet(() -> new BackfillBatchResult(0, -1, -1, null, false, false));
    }

    public BackfillBatchResult backfillMergeRequests(
            Long scopeId,
            Repository repository,
            @Nullable String cursor,
            int maxItems,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");

        int totalProcessed = 0;
        int minIid = Integer.MAX_VALUE;
        int maxIid = -1;
        int skipped = 0;
        String retryCursor = null;
        String currentCursor = cursor;

        try {
            int remaining = maxItems;
            GitLabPageInfo lastPage = null;

            int pagesRead = 0;

            HttpGraphQlClient client =
                    graphQlClientProvider.forScope(scopeId, gitLabProperties.extendedGraphqlTimeout());
            while (remaining > 0 && pagesRead < GitLabSyncConstants.BACKFILL_MAX_PAGES_PER_BATCH) {
                pagesRead++;
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                int rateLimitRemaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = Math.min(
                        GitLabSyncConstants.adaptPageSize(GitLabSyncConstants.ISSUE_SYNC_PAGE_SIZE, rateLimitRemaining),
                        remaining);

                var pageRead = admission.renewed(read);
                Instant fetchedAt = Instant.now();
                ClientGraphQlResponse response =
                        ScmGraphQlRead.execute(client.documentName(GET_PROJECT_MRS_HISTORICAL_DOCUMENT)
                                .variable("fullPath", projectPath)
                                .variable("first", pageSize)
                                .variable("after", currentCursor));

                var handleResult = responseHandler.handle(response, "historical MRs for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    return BackfillBatchResult.abortedWithError();
                }

                var page = Objects.requireNonNull(response);
                if (!responseHandler.isWholePage(page, "project.mergeRequests")) {
                    log.warn("Incomplete historical merge request page: project={}", safeProjectPath);
                    return BackfillBatchResult.abortedWithError();
                }

                // The nodes as GitLab sent them: decoding them into maps again would drop an explicit
                // "headPipeline": null. A listing that is not a list of objects applies none of its nodes.
                var nodesField = page.field("project.mergeRequests.nodes");
                Object listed = nodesField.getValue();
                if (!(listed instanceof List<?> mergeRequests)
                        || !mergeRequests.stream().allMatch(node -> node instanceof Map<?, ?>)) {
                    throw new GitLabSyncException("Unreadable historical merge request nodes");
                }
                List<Map<String, Object>> nodes = Objects.requireNonNull(nodesField.getValue());

                for (int index = 0; index < nodes.size(); index++) {
                    Map<String, Object> mrNode = nodes.get(index);
                    try {
                        Object iidObj = mrNode.get("iid");
                        if (iidObj != null) {
                            int iid = iidObj instanceof Number n
                                    ? n.intValue()
                                    : Integer.parseInt(String.valueOf(iidObj));
                            minIid = Math.min(minIid, iid);
                            maxIid = Math.max(maxIid, iid);
                        }
                        processMrNode(
                                page,
                                "project.mergeRequests.nodes[" + index + "]",
                                mrNode,
                                repository,
                                scopeId,
                                fetchedAt,
                                pageRead);
                        totalProcessed++;
                    } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                        throw conflict;
                    } catch (Exception e) {
                        if (skipped++ == 0) retryCursor = currentCursor;
                        log.warn(
                                "Error in historical MR backfill: project={}, iid={}",
                                safeProjectPath,
                                mrNode.get("iid"),
                                e);
                    }
                }

                remaining -= nodes.size();

                lastPage = Objects.requireNonNull(
                        page.field("project.mergeRequests.pageInfo").toEntity(GitLabPageInfo.class));
                if (!lastPage.hasNextPage()) break;

                String nextCursor = lastPage.endCursor();
                if (nextCursor == null || nextCursor.isBlank()) {
                    log.warn("Historical merge request page has no continuation cursor: project={}", safeProjectPath);
                    return BackfillBatchResult.abortedWithError();
                }
                if (responseHandler.isPaginationLoop(
                        nextCursor, currentCursor, "historical MRs for " + safeProjectPath, log)) {
                    return BackfillBatchResult.abortedWithError();
                }
                currentCursor = nextCursor;

                Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
            }

            boolean complete = lastPage != null && !lastPage.hasNextPage();
            String resumeCursor = lastPage == null || complete ? null : currentCursor;

            if (totalProcessed > 0) {
                log.info(
                        "Historical MR backfill batch: project={}, processed={}, iidRange=[{},{}]",
                        safeProjectPath,
                        totalProcessed,
                        minIid,
                        maxIid);
            }

            if (!admission.current(read)) return new BackfillBatchResult(0, -1, -1, null, false, false);

            return new BackfillBatchResult(
                    totalProcessed,
                    minIid == Integer.MAX_VALUE ? -1 : minIid,
                    maxIid,
                    resumeCursor,
                    complete,
                    false,
                    skipped,
                    retryCursor);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.info("Historical MR backfill interrupted: project={}", safeProjectPath);
            return BackfillBatchResult.abortedWithError();
        } catch (ConcurrencyFailureException conflict) {
            log.atWarn()
                    .addKeyValue("event.name", "integration.mirror.write.conflict")
                    .addKeyValue("error.type", conflict.getClass().getName())
                    .addKeyValue("workspace.id", scopeId)
                    .log("Mirror write conflicts with another transaction");
            return BackfillBatchResult.abortedWithError();
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.warn("Historical MR backfill failed: project={}", safeProjectPath, e);
            return BackfillBatchResult.abortedWithError();
        }
    }

    // processMrNode — delegates to focused extraction helpers

    /**
     * Processes the merge request {@code node} read at {@code nodePath} of {@code response}; the path names it for the
     * field errors that belong to it alone ({@link GitLabMergeRequestFields}).
     *
     * @return the stored merge request, or {@code null} when it was skipped or refused because its number holds
     *     another merge request
     */
    @Nullable
    private PullRequest processMrNode(
            ClientGraphQlResponse response,
            String nodePath,
            Map<String, Object> node,
            Repository repository,
            Long scopeId,
            Instant fetchedAt,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        ScalarFields fields = extractScalarFields(response, nodePath, node);
        String mrContext = sanitizeForLog(projectPath) + "!" + fields.iid();
        DiffStats diff = extractDiffStats(response, nodePath, node);
        UserFields author = extractUserFields(node, "author");
        UserFields mergeUser = extractUserFields(node, "mergeUser");

        List<GitLabMergeRequestProcessor.SyncLabelData> syncLabels =
                extractLabels(node, scopeId, projectPath, fields.iid(), mrContext);
        List<GitLabMergeRequestProcessor.SyncUserData> syncAssignees =
                extractAssignees(node, scopeId, projectPath, fields.iid(), mrContext);
        List<GitLabMergeRequestProcessor.SyncReviewerData> syncReviewers =
                extractReviewers(response, nodePath, node, scopeId, projectPath, fields.iid(), mrContext);
        List<GitLabMergeRequestProcessor.SyncUserData> syncApprovers =
                extractApprovers(response, nodePath, node, scopeId, projectPath, fields.iid(), mrContext);
        List<GitLabMergeRequestProcessor.SyncUserData> syncParticipants = extractParticipants(node, mrContext);

        @SuppressWarnings("unchecked")
        GitLabMilestoneDTO milestone = GitLabMilestoneDTO.fromGraphQlNode((Map<String, Object>) node.get("milestone"));
        GitLabHeadPipeline headPipeline = GitLabMergeRequestFields.headPipeline(response, nodePath, node);

        // One REST request per merge request that moved: the closes-issues route is the only place
        // GitLab states the links, and a merge request that did not change did not change them.
        List<GitLabClosingIssueClient.IssueRef> closingIssues = null;
        Integer iid = parseIid(fields.iid());
        if (iid != null && mergeRequestProcessor.closingIssuesStale(repository, iid, fields.updatedAt())) {
            closingIssues = closingIssueClient.closesIssues(scopeId, repository.getNativeId(), iid);
        }

        var approvalRows = iid != null
                        && syncApprovers != null
                        && "merged".equalsIgnoreCase(fields.state())
                        && !GitLabMergeRequestReadiness.isSettling(fields.detailedMergeStatus())
                ? approvalClient.read(scopeId, repository.getNativeId(), iid)
                : null;

        var syncData = new GitLabMergeRequestProcessor.SyncMergeRequestData(
                fields.globalId(),
                fields.iid(),
                fields.title(),
                fields.description(),
                fields.state(),
                fields.draft(),
                fields.mergeable(),
                fields.detailedMergeStatus(),
                fields.approved(),
                fields.webUrl(),
                fields.createdAt(),
                fields.updatedAt(),
                fields.closedAt(),
                fields.mergedAt(),
                fields.commitCount(),
                diff.additions(),
                diff.deletions(),
                diff.fileCount(),
                fields.sourceBranch(),
                fields.targetBranch(),
                fields.diffHeadSha(),
                fields.baseSha(),
                fields.mergeCommitSha(),
                fields.discussionLocked(),
                fields.userNotesCount(),
                author.globalId(),
                author.username(),
                author.name(),
                author.avatarUrl(),
                author.webUrl(),
                author.publicEmail(),
                author.bot(),
                mergeUser.globalId(),
                mergeUser.username(),
                mergeUser.name(),
                mergeUser.avatarUrl(),
                mergeUser.webUrl(),
                mergeUser.publicEmail(),
                mergeUser.bot(),
                syncLabels,
                syncAssignees,
                syncReviewers,
                syncApprovers,
                syncParticipants,
                milestone,
                headPipeline,
                closingIssues,
                approvalRows);
        GitLabItemWrite<PullRequest> write = RefusedReviewRetry.run(() -> admission.write(
                        read,
                        () -> mergeRequestProcessor.processFromSync(
                                syncData,
                                ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITLAB)
                                        .withObservedAt(fetchedAt))))
                .orElse(null);
        // A refused merge request is not synced and has no discussions to read: its number holds another one.
        PullRequest pr = write instanceof GitLabItemWrite.Stored<PullRequest> stored ? stored.item() : null;

        // A zero user-note count does not cover system-note history or establish a first whole discussion read.
        // Uses discussion-based sync to preserve thread structure, resolution state, and diff positions.
        if (pr != null
                && iid != null
                && (!Boolean.TRUE.equals(pr.getDiscussionReadWhole())
                        || pr.hasUnstoredNotes()
                        || readsDiscussions(
                                fields.userNotesCount(),
                                syncApprovers != null && !syncApprovers.isEmpty(),
                                fields.state()))) {
            try {
                discussionSyncService.syncDiscussionsForMergeRequest(scopeId, repository, iid, pr, read);
            } catch (ConcurrencyFailureException | RefusedReviewRetry.Failed incomplete) {
                throw incomplete;
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (Exception e) {
                log.error("Discussion sync failed for MR: context={}", mrContext, e);
            }
        }

        return pr;
    }

    /**
     * Whether a merge request's discussions are fetched at all: the gate spares one request per
     * untouched open MR whose discussion was already read whole. The review decisions — an approval's time,
     * a request for changes, an unapproval — live in system notes, which {@code userNotesCount} does not count, so an MR with an
     * approver or one that has left the open state is read regardless. An unknown count cannot skip a read.
     */
    static boolean readsDiscussions(@Nullable Integer userNotesCount, boolean hasApprover, @Nullable String state) {
        return userNotesCount == null || userNotesCount > 0 || hasApprover || !"opened".equalsIgnoreCase(state);
    }

    private static @Nullable Integer parseIid(@Nullable String iid) {
        try {
            return iid == null ? null : Integer.valueOf(iid);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static ScalarFields extractScalarFields(
            ClientGraphQlResponse response, String nodePath, Map<String, Object> node) {
        String globalId = (String) node.get("id");
        String iid = String.valueOf(node.get("iid"));
        String title = (String) node.get("title");
        String description = (String) node.get("description");
        String state = (String) node.get("state");
        String webUrl = (String) node.get("webUrl");
        String createdAt = node.get("createdAt") != null ? node.get("createdAt").toString() : null;
        // The version and head a page read: where GitLab failed to give them, unknown rather than the stored ones.
        String updatedAt =
                GitLabMergeRequestFields.failed(response, nodePath + ".updatedAt") || node.get("updatedAt") == null
                        ? null
                        : node.get("updatedAt").toString();
        String closedAt = node.get("closedAt") != null ? node.get("closedAt").toString() : null;
        String mergedAt = node.get("mergedAt") != null ? node.get("mergedAt").toString() : null;
        boolean draft = Boolean.TRUE.equals(node.get("draft"));
        // Where GitLab failed to give these, they are unknown, never a merge status or a refusal.
        Boolean mergeable = GitLabMergeRequestFields.failed(response, nodePath + ".mergeable")
                ? null
                : (Boolean) node.get("mergeable");
        String detailedMergeStatus = GitLabMergeRequestFields.failed(response, nodePath + ".detailedMergeStatus")
                ? null
                : (String) node.get("detailedMergeStatus");
        Boolean approved = GitLabMergeRequestFields.approved(response, nodePath, node);
        Integer commitCount = GitLabMergeRequestFields.count(response, nodePath, node, "commitCount");
        Integer userNotesCount = GitLabMergeRequestFields.count(response, nodePath, node, "userNotesCount");
        Boolean discussionLocked = GitLabMergeRequestFields.failed(response, nodePath + ".discussionLocked")
                ? null
                : (Boolean) node.get("discussionLocked");
        String sourceBranch = (String) node.get("sourceBranch");
        String targetBranch = GitLabMergeRequestFields.failed(response, nodePath + ".targetBranch")
                ? null
                : (String) node.get("targetBranch");
        String diffHeadSha = GitLabMergeRequestFields.failed(response, nodePath + ".diffHeadSha")
                ? null
                : (String) node.get("diffHeadSha");
        String mergeCommitSha = (String) node.get("mergeCommitSha");

        // A base only beside the head GitLab paired it with; never beside a failed, absent or other head.
        var pair = GitLabMergeRequestFields.diffRefs(response, nodePath, node, diffHeadSha);
        String baseSha = pair == null ? null : pair.base();

        return new ScalarFields(
                globalId,
                iid,
                title,
                description,
                state,
                draft,
                mergeable,
                detailedMergeStatus,
                approved,
                webUrl,
                createdAt,
                updatedAt,
                closedAt,
                mergedAt,
                commitCount,
                userNotesCount,
                discussionLocked,
                sourceBranch,
                targetBranch,
                diffHeadSha,
                baseSha,
                mergeCommitSha);
    }

    @SuppressWarnings("unchecked")
    private static DiffStats extractDiffStats(
            ClientGraphQlResponse response, String nodePath, Map<String, Object> node) {
        Map<String, Object> diffStats = (Map<String, Object>) node.get("diffStatsSummary");
        if (diffStats == null) {
            return DiffStats.UNKNOWN;
        }
        String path = nodePath + ".diffStatsSummary";
        Integer additions = GitLabMergeRequestFields.count(response, path, diffStats, "additions");
        Integer deletions = GitLabMergeRequestFields.count(response, path, diffStats, "deletions");
        Integer fileCount = GitLabMergeRequestFields.count(response, path, diffStats, "fileCount");
        return new DiffStats(additions, deletions, fileCount);
    }

    // User field extraction (reusable for author, mergeUser)

    @SuppressWarnings("unchecked")
    private static UserFields extractUserFields(Map<String, Object> node, String fieldName) {
        Map<String, Object> userMap = (Map<String, Object>) node.get(fieldName);
        if (userMap == null) {
            return UserFields.EMPTY;
        }
        return new UserFields(
                (String) userMap.get("id"),
                (String) userMap.get("username"),
                (String) userMap.get("name"),
                (String) userMap.get("avatarUrl"),
                (String) userMap.get("webUrl"),
                (String) userMap.get("publicEmail"),
                GitLabUserLookup.botOf(userMap));
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncLabelData> extractLabels(
            Map<String, Object> node, Long scopeId, String projectPath, @Nullable String iid, String context) {
        Map<String, Object> labelsMap = (Map<String, Object>) node.get("labels");
        if (labelsMap == null) return null;

        List<Map<String, Object>> labelNodes = (List<Map<String, Object>>) labelsMap.get("nodes");
        if (labelNodes == null) return null;

        List<GitLabMergeRequestProcessor.SyncLabelData> syncLabels = new ArrayList<>(labelNodes.size());
        for (Map<String, Object> lbl : labelNodes) {
            syncLabels.add(new GitLabMergeRequestProcessor.SyncLabelData(
                    (String) lbl.get("id"), (String) lbl.get("title"), (String) lbl.get("color")));
        }

        NestedOverflow overflow = detectNestedOverflow(labelsMap, "labels", labelNodes.size(), context);
        if (overflow.hasOverflow()) {
            List<GitLabMergeRequestProcessor.SyncLabelData> remaining =
                    fetchRemainingLabels(scopeId, projectPath, iid, overflow.endCursor(), context);
            if (remaining == null) {
                // Do not reconcile with incomplete source-of-truth data.
                return null;
            }
            syncLabels.addAll(remaining);
        }

        return syncLabels;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncUserData> extractAssignees(
            Map<String, Object> node, Long scopeId, String projectPath, @Nullable String iid, String context) {
        Map<String, Object> assigneesMap = (Map<String, Object>) node.get("assignees");
        if (assigneesMap == null) return null;

        List<Map<String, Object>> assigneeNodes = (List<Map<String, Object>>) assigneesMap.get("nodes");
        if (assigneeNodes == null) return null;

        List<GitLabMergeRequestProcessor.SyncUserData> syncAssignees = new ArrayList<>(assigneeNodes.size());
        for (Map<String, Object> a : assigneeNodes) {
            syncAssignees.add(GitLabMergeRequestFields.user(a));
        }

        NestedOverflow overflow = detectNestedOverflow(assigneesMap, "assignees", assigneeNodes.size(), context);
        if (overflow.hasOverflow()) {
            List<GitLabMergeRequestProcessor.SyncUserData> remaining =
                    fetchRemainingAssignees(scopeId, projectPath, iid, overflow.endCursor(), context);
            if (remaining == null) {
                // Do not reconcile with incomplete source-of-truth data.
                return null;
            }
            syncAssignees.addAll(remaining);
        }

        return syncAssignees;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncReviewerData> extractReviewers(
            ClientGraphQlResponse response,
            String nodePath,
            Map<String, Object> node,
            Long scopeId,
            String projectPath,
            @Nullable String iid,
            String context) {
        List<Map<String, Object>> reviewerNodes = GitLabMergeRequestFields.nodes(response, nodePath, node, "reviewers");
        if (reviewerNodes == null) return null; // Not read, or read with an error: unknown, not empty
        Map<String, Object> reviewersMap = (Map<String, Object>) Objects.requireNonNull(node.get("reviewers"));

        List<GitLabMergeRequestProcessor.SyncReviewerData> syncReviewers = new ArrayList<>(reviewerNodes.size());
        for (Map<String, Object> r : reviewerNodes) {
            syncReviewers.add(GitLabMergeRequestFields.reviewer(r));
        }

        NestedOverflow overflow = detectNestedOverflow(reviewersMap, "reviewers", reviewerNodes.size(), context);
        if (overflow.hasOverflow()) {
            List<GitLabMergeRequestProcessor.SyncReviewerData> remaining =
                    fetchRemainingReviewers(scopeId, projectPath, iid, overflow.endCursor(), context);
            if (remaining == null) {
                return null; // Do not reconcile with incomplete data
            }
            syncReviewers.addAll(remaining);
        }

        return syncReviewers;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncUserData> extractApprovers(
            ClientGraphQlResponse response,
            String nodePath,
            Map<String, Object> node,
            Long scopeId,
            String projectPath,
            @Nullable String iid,
            String context) {
        // A list GitLab failed to give is unknown: read as empty, it would dismiss every approval.
        List<Map<String, Object>> approverNodes =
                GitLabMergeRequestFields.nodes(response, nodePath, node, "approvedBy");
        if (approverNodes == null) return null;
        Map<String, Object> approvedByMap = (Map<String, Object>) Objects.requireNonNull(node.get("approvedBy"));

        List<GitLabMergeRequestProcessor.SyncUserData> syncApprovers = new ArrayList<>(approverNodes.size());
        for (Map<String, Object> a : approverNodes) {
            syncApprovers.add(GitLabMergeRequestFields.user(a));
        }

        NestedOverflow overflow = detectNestedOverflow(approvedByMap, "approvedBy", approverNodes.size(), context);
        if (overflow.hasOverflow()) {
            List<GitLabMergeRequestProcessor.SyncUserData> remaining =
                    fetchRemainingApprovers(scopeId, projectPath, iid, overflow.endCursor(), context);
            if (remaining == null) {
                return null; // Do not reconcile with incomplete data
            }
            syncApprovers.addAll(remaining);
        }

        return syncApprovers;
    }

    // Participants extraction (identity-harvest only, best-effort)

    /**
     * Extracts the participants connection as a list of {@link GitLabMergeRequestProcessor.SyncUserData}.
     * <p>
     * Participants are harvested purely to seed {@link de.tum.cit.aet.hephaestus.work.scm.domain.user.User}
     * rows for anyone who has interacted with the merge request (notes, reviews, approvals, etc.).
     * They are <em>not</em> attached to the MR as a relationship — the entity has no participants column.
     * <p>
     * Overflow is observable via the warning in {@link #detectNestedOverflow} but we deliberately
     * skip follow-up pagination: missed participants will surface naturally via their own
     * notes/reviews/commits, which each carry identity data.
     */
    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncUserData> extractParticipants(
            Map<String, Object> node, String context) {
        Map<String, Object> participantsMap = (Map<String, Object>) node.get("participants");
        if (participantsMap == null) return null;

        List<Map<String, Object>> participantNodes = (List<Map<String, Object>>) participantsMap.get("nodes");
        if (participantNodes == null) return null;

        List<GitLabMergeRequestProcessor.SyncUserData> syncParticipants = new ArrayList<>(participantNodes.size());
        for (Map<String, Object> p : participantNodes) {
            syncParticipants.add(GitLabMergeRequestFields.user(p));
        }

        // Observability only — identity harvest is best-effort.
        detectNestedOverflow(participantsMap, "participants", participantNodes.size(), context);

        return syncParticipants;
    }

    // Nested overflow detection and follow-up pagination

    private record NestedOverflow(
            boolean hasOverflow, @Nullable String endCursor, int count) {}

    // Not GitHub's GraphQlConnectionOverflowDetector: it belongs to the GitHub adapter and only reports a truncated
    // list, where GitLab's follow-up pagination also needs the connection's end cursor to read the rest.
    @SuppressWarnings("unchecked")
    private static NestedOverflow detectNestedOverflow(
            Map<String, Object> connectionMap, String connectionName, int fetchedCount, String context) {
        int count = -1;
        Object countField = connectionMap.get("count");
        if (countField instanceof Number number) {
            count = number.intValue();
        }

        Map<String, Object> pageInfo = (Map<String, Object>) connectionMap.get("pageInfo");
        boolean hasNextPage = pageInfo != null && Boolean.TRUE.equals(pageInfo.get("hasNextPage"));
        String endCursor = pageInfo != null ? (String) pageInfo.get("endCursor") : null;

        boolean overflow = hasNextPage || (count >= 0 && count > fetchedCount);

        if (overflow) {
            log.warn(
                    "GraphQL nested connection overflow: connection={}, fetchedCount={}, count={}, "
                            + "hasNextPage={}, context={}",
                    connectionName,
                    fetchedCount,
                    count,
                    hasNextPage,
                    context);
        }

        return new NestedOverflow(overflow, endCursor, count);
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncLabelData> fetchRemainingLabels(
            Long scopeId, String projectPath, @Nullable String iid, @Nullable String afterCursor, String context) {
        if (afterCursor == null) return null;

        List<GitLabMergeRequestProcessor.SyncLabelData> allRemaining = new ArrayList<>();
        String cursor = afterCursor;
        String previousLabelCursor = null;
        int followUpPages = 0;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (cursor != null && followUpPages < GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_MR_LABELS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", iid)
                        .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "remaining MR labels for " + context, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    break;
                }

                @SuppressWarnings("rawtypes")
                List mrNodesRaw = Objects.requireNonNull(response)
                        .field("project.mergeRequests.nodes")
                        .toEntityList(Map.class);
                List<Map<String, Object>> mrNodes = (List<Map<String, Object>>) mrNodesRaw;

                if (mrNodes == null || mrNodes.isEmpty()) break;

                Map<String, Object> labelsMap =
                        (Map<String, Object>) mrNodes.get(0).get("labels");
                if (labelsMap == null) break;

                List<Map<String, Object>> labelNodes = (List<Map<String, Object>>) labelsMap.get("nodes");
                if (labelNodes == null || labelNodes.isEmpty()) break;

                for (Map<String, Object> lbl : labelNodes) {
                    allRemaining.add(new GitLabMergeRequestProcessor.SyncLabelData(
                            (String) lbl.get("id"), (String) lbl.get("title"), (String) lbl.get("color")));
                }

                Map<String, Object> pageInfo = (Map<String, Object>) labelsMap.get("pageInfo");
                if (pageInfo == null || !Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) break;
                cursor = (String) pageInfo.get("endCursor");
                if (responseHandler.isPaginationLoop(
                        cursor, previousLabelCursor, "remaining MR labels for " + context, log)) {
                    break;
                }
                previousLabelCursor = cursor;
                followUpPages++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("Error during label follow-up pagination, aborting to prevent data loss: context={}", context, e);
            return null;
        }

        if (!allRemaining.isEmpty()) {
            log.info(
                    "Fetched {} additional MR labels via follow-up pagination: context={}",
                    allRemaining.size(),
                    context);
        }

        return allRemaining;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncUserData> fetchRemainingAssignees(
            Long scopeId, String projectPath, @Nullable String iid, @Nullable String afterCursor, String context) {
        if (afterCursor == null) return null;

        List<GitLabMergeRequestProcessor.SyncUserData> allRemaining = new ArrayList<>();
        String cursor = afterCursor;
        String previousAssigneeCursor = null;
        int followUpPages = 0;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (cursor != null && followUpPages < GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_MR_ASSIGNEES_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", iid)
                        .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "remaining MR assignees for " + context, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    break;
                }

                @SuppressWarnings("rawtypes")
                List mrNodesRaw = Objects.requireNonNull(response)
                        .field("project.mergeRequests.nodes")
                        .toEntityList(Map.class);
                List<Map<String, Object>> mrNodes = (List<Map<String, Object>>) mrNodesRaw;

                if (mrNodes == null || mrNodes.isEmpty()) break;

                Map<String, Object> assigneesMap =
                        (Map<String, Object>) mrNodes.get(0).get("assignees");
                if (assigneesMap == null) break;

                List<Map<String, Object>> assigneeNodes = (List<Map<String, Object>>) assigneesMap.get("nodes");
                if (assigneeNodes == null || assigneeNodes.isEmpty()) break;

                for (Map<String, Object> a : assigneeNodes) {
                    allRemaining.add(GitLabMergeRequestFields.user(a));
                }

                Map<String, Object> pageInfo = (Map<String, Object>) assigneesMap.get("pageInfo");
                if (pageInfo == null || !Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) break;
                cursor = (String) pageInfo.get("endCursor");
                if (responseHandler.isPaginationLoop(
                        cursor, previousAssigneeCursor, "remaining MR assignees for " + context, log)) {
                    break;
                }
                previousAssigneeCursor = cursor;
                followUpPages++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn(
                    "Error during assignee follow-up pagination, aborting to prevent data loss: context={}",
                    context,
                    e);
            return null;
        }

        if (!allRemaining.isEmpty()) {
            log.info(
                    "Fetched {} additional MR assignees via follow-up pagination: context={}",
                    allRemaining.size(),
                    context);
        }

        return allRemaining;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncReviewerData> fetchRemainingReviewers(
            Long scopeId, String projectPath, @Nullable String iid, @Nullable String afterCursor, String context) {
        if (afterCursor == null) return null;

        List<GitLabMergeRequestProcessor.SyncReviewerData> allRemaining = new ArrayList<>();
        String cursor = afterCursor;
        String previousReviewerCursor = null;
        int followUpPages = 0;
        // Only the list's own end makes it whole: a page limit or a repeating cursor stops early.
        boolean reachedEnd = false;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (cursor != null && followUpPages < GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_MR_REVIEWERS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", iid)
                        .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "remaining MR reviewers for " + context, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    return null;
                }

                @SuppressWarnings("rawtypes")
                List mrNodesRaw = Objects.requireNonNull(response)
                        .field("project.mergeRequests.nodes")
                        .toEntityList(Map.class);
                List<Map<String, Object>> mrNodes = (List<Map<String, Object>>) mrNodesRaw;

                if (mrNodes == null || mrNodes.isEmpty()) {
                    reachedEnd = true;
                    break;
                }

                if (GitLabMergeRequestFields.failed(response, "project.mergeRequests.nodes[0].reviewers")) {
                    return null;
                }
                Map<String, Object> reviewersMap =
                        (Map<String, Object>) mrNodes.get(0).get("reviewers");
                if (reviewersMap == null) {
                    reachedEnd = true;
                    break;
                }

                List<Map<String, Object>> reviewerNodes = (List<Map<String, Object>>) reviewersMap.get("nodes");
                if (reviewerNodes == null) {
                    return null;
                }
                if (reviewerNodes.isEmpty()) {
                    reachedEnd = true;
                    break;
                }

                for (Map<String, Object> r : reviewerNodes) {
                    allRemaining.add(GitLabMergeRequestFields.reviewer(r));
                }

                Map<String, Object> pageInfo = (Map<String, Object>) reviewersMap.get("pageInfo");
                if (pageInfo == null || !Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) {
                    reachedEnd = true;
                    break;
                }
                cursor = (String) pageInfo.get("endCursor");
                if (responseHandler.isPaginationLoop(
                        cursor, previousReviewerCursor, "remaining MR reviewers for " + context, log)) {
                    break;
                }
                previousReviewerCursor = cursor;
                followUpPages++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn(
                    "Error during reviewer follow-up pagination, aborting to prevent data loss: context={}",
                    context,
                    e);
            return null;
        }

        if (!reachedEnd) {
            log.warn(
                    "Reviewer follow-up pagination stopped before the list ended, keeping the stored reviewers:"
                            + " context={}",
                    context);
            return null;
        }

        if (!allRemaining.isEmpty()) {
            log.info(
                    "Fetched {} additional MR reviewers via follow-up pagination: context={}",
                    allRemaining.size(),
                    context);
        }

        return allRemaining;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabMergeRequestProcessor.SyncUserData> fetchRemainingApprovers(
            Long scopeId, String projectPath, @Nullable String iid, @Nullable String afterCursor, String context) {
        if (afterCursor == null) return null;

        List<GitLabMergeRequestProcessor.SyncUserData> allRemaining = new ArrayList<>();
        String cursor = afterCursor;
        String previousApproverCursor = null;
        int followUpPages = 0;
        // As for reviewers: only the list's own end makes it whole, and a part-read list would dismiss the rest.
        boolean reachedEnd = false;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (cursor != null && followUpPages < GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_MR_APPROVALS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", iid)
                        .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "remaining MR approvers for " + context, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    return null;
                }

                @SuppressWarnings("rawtypes")
                List mrNodesRaw = Objects.requireNonNull(response)
                        .field("project.mergeRequests.nodes")
                        .toEntityList(Map.class);
                List<Map<String, Object>> mrNodes = (List<Map<String, Object>>) mrNodesRaw;

                if (mrNodes == null || mrNodes.isEmpty()) {
                    reachedEnd = true;
                    break;
                }

                if (GitLabMergeRequestFields.failed(response, "project.mergeRequests.nodes[0].approvedBy")) {
                    return null;
                }
                Map<String, Object> approvedByMap =
                        (Map<String, Object>) mrNodes.get(0).get("approvedBy");
                if (approvedByMap == null) {
                    reachedEnd = true;
                    break;
                }

                List<Map<String, Object>> approverNodes = (List<Map<String, Object>>) approvedByMap.get("nodes");
                if (approverNodes == null) {
                    return null;
                }
                if (approverNodes.isEmpty()) {
                    reachedEnd = true;
                    break;
                }

                for (Map<String, Object> a : approverNodes) {
                    allRemaining.add(GitLabMergeRequestFields.user(a));
                }

                Map<String, Object> pageInfo = (Map<String, Object>) approvedByMap.get("pageInfo");
                if (pageInfo == null || !Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) {
                    reachedEnd = true;
                    break;
                }
                cursor = (String) pageInfo.get("endCursor");
                if (responseHandler.isPaginationLoop(
                        cursor, previousApproverCursor, "remaining MR approvers for " + context, log)) {
                    break;
                }
                previousApproverCursor = cursor;
                followUpPages++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn(
                    "Error during approver follow-up pagination, aborting to prevent data loss: context={}",
                    context,
                    e);
            return null;
        }

        if (!reachedEnd) {
            log.warn(
                    "Approver follow-up pagination stopped before the list ended, keeping the stored approvals:"
                            + " context={}",
                    context);
            return null;
        }

        if (!allRemaining.isEmpty()) {
            log.info(
                    "Fetched {} additional MR approvers via follow-up pagination: context={}",
                    allRemaining.size(),
                    context);
        }

        return allRemaining;
    }
}
