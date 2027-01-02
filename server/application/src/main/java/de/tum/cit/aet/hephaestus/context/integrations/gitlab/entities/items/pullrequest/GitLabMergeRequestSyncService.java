package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentWindow;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.BackfillBatchResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabRetryPage;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.SyncLabelData;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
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
    private final GitLabListReader lists;

    public GitLabMergeRequestSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabMergeRequestProcessor mergeRequestProcessor,
            GitLabDiscussionSyncService discussionSyncService,
            GitLabClosingIssueClient closingIssueClient,
            GitLabSyncProperties gitLabProperties,
            GitLabApprovalClient approvalClient,
            GitLabProjectAdmission admission,
            GitLabReadProgress progress,
            GitLabListReader lists) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.mergeRequestProcessor = mergeRequestProcessor;
        this.discussionSyncService = discussionSyncService;
        this.closingIssueClient = closingIssueClient;
        this.gitLabProperties = gitLabProperties;
        this.approvalClient = approvalClient;
        this.admission = admission;
        this.progress = progress;
        this.lists = lists;
    }

    public SyncResult syncMergeRequests(Long scopeId, Project project, @Nullable OffsetDateTime updatedAfter) {
        return admission
                .capture(scopeId, project)
                .map(read -> syncMergeRequests(scopeId, project, updatedAfter, null, read)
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
            Project project,
            @Nullable OffsetDateTime updatedAfter,
            @Nullable RecentWindow window,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = project.getPathWithNamespace();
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
        boolean capped = false;
        int reportedTotalCount = -1;

        try {
            HttpGraphQlClient client =
                    graphQlClientProvider.forScope(scopeId, gitLabProperties.extendedGraphqlTimeout());
            var retries = new GitLabRetryPage(progress, SyncCursorKind.PULL_REQUEST, runStart);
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
                List<String> numbers = retries.oldest(pageRead, pageSize);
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
                    retries.stop();
                    continue;
                }

                var handleResult = responseHandler.handle(response, "merge requests for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT
                        || !retries.accept(Objects.requireNonNull(response), pageRead, numbers, responseHandler)) {
                    if (retry) {
                        retries.stop();
                        continue;
                    }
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
                        var mergeRequestRead = processMrNode(
                                Objects.requireNonNull(response),
                                "project.mergeRequests.nodes[" + index + "]",
                                mrNode,
                                project,
                                scopeId,
                                fetchedAt,
                                pageRead);
                        if (mergeRequestRead.stored()) {
                            // One whose discussions GitLab did not give keeps waiting if it waited before.
                            if (mergeRequestRead.discussionsEnded()) retries.stored(mrNode);
                            totalSynced++;
                        } else {
                            totalSkipped++;
                        }
                    } catch (ConcurrencyFailureException | SyncRunLostException conflict) {
                        throw conflict;
                    } catch (Exception e) {
                        if (Thread.currentThread().isInterrupted()) throw e;
                        retries.failed(pageRead, mrNode);
                        log.warn(
                                "GitLab merge request write failed: projectPath={}, mrIid={}, failure={}",
                                safeProjectPath,
                                mrNode.get("iid"),
                                e.getClass().getSimpleName());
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
        boolean unfinishedDiscussion = discussionSyncService.hasUnfinishedReadSince(project, runStart);
        if (errorAborted) {
            result = SyncResult.abortedError(totalSynced);
        } else if (rateLimitAborted) {
            result = SyncResult.abortedRateLimit(totalSynced);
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
            @Nullable Boolean draft,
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
     * @param project the project to backfill
     * @param cursor     pagination cursor from a previous batch (null for first batch)
     * @param maxItems   max items to process in this batch
     * @return backfill batch result with IID range and next cursor
     */
    public BackfillBatchResult backfillMergeRequests(
            Long scopeId, Project project, @Nullable String cursor, int maxItems) {
        return admission
                .capture(scopeId, project)
                .map(read -> backfillMergeRequests(scopeId, project, cursor, maxItems, read))
                .orElseGet(() -> new BackfillBatchResult(0, -1, -1, null, false, false));
    }

    public BackfillBatchResult backfillMergeRequests(
            Long scopeId,
            Project project,
            @Nullable String cursor,
            int maxItems,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = project.getPathWithNamespace();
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
                                project,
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
     * @param stored false when the merge request was skipped or refused because its number holds another one
     * @param discussionsEnded whether no discussion of the merge request is left to read
     */
    private record MergeRequestRead(boolean stored, boolean discussionsEnded) {}

    /**
     * Processes the merge request {@code node} read at {@code nodePath} of {@code response}; the path names it for the
     * field errors that belong to it alone ({@link GitLabMergeRequestFields}).
     */
    private MergeRequestRead processMrNode(
            ClientGraphQlResponse response,
            String nodePath,
            Map<String, Object> node,
            Project project,
            Long scopeId,
            Instant fetchedAt,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = project.getPathWithNamespace();
        ScalarFields fields = extractScalarFields(response, nodePath, node);
        String mrContext = sanitizeForLog(projectPath) + "!" + fields.iid();
        DiffStats diff = extractDiffStats(response, nodePath, node);
        UserFields author = extractUserFields(node, "author");
        UserFields mergeUser = extractUserFields(node, "mergeUser");

        List<SyncLabelData> syncLabels = GitLabListReader.wholeOrNull(lists.startingWith(
                response,
                nodePath,
                scopeId,
                listOf(node, projectPath, GET_MR_LABELS_DOCUMENT, "labels", SyncLabelData::from)));
        List<GitLabUserLookup> syncAssignees = GitLabListReader.wholeOrNull(lists.startingWith(
                response,
                nodePath,
                scopeId,
                listOf(node, projectPath, GET_MR_ASSIGNEES_DOCUMENT, "assignees", GitLabUserLookup::from)));
        List<GitLabMergeRequestProcessor.SyncReviewerData> syncReviewers =
                GitLabListReader.wholeOrNull(lists.startingWith(
                        response,
                        nodePath,
                        scopeId,
                        listOf(
                                node,
                                projectPath,
                                GET_MR_REVIEWERS_DOCUMENT,
                                "reviewers",
                                GitLabMergeRequestFields::reviewer)));
        // Read as empty, an unknown list would dismiss every approval.
        List<GitLabUserLookup> syncApprovers = GitLabListReader.wholeOrNull(lists.startingWith(
                response,
                nodePath,
                scopeId,
                listOf(node, projectPath, GET_MR_APPROVALS_DOCUMENT, "approvedBy", GitLabUserLookup::from)));
        if (!GitLabMergeRequestFields.counted(node, "reviewers", syncReviewers)) syncReviewers = null;
        if (!GitLabMergeRequestFields.counted(node, "approvedBy", syncApprovers)) syncApprovers = null;
        List<GitLabUserLookup> syncParticipants = participants(node);

        @SuppressWarnings("unchecked")
        GitLabMilestoneDTO milestone = GitLabMilestoneDTO.fromGraphQlNode((Map<String, Object>) node.get("milestone"));
        GitLabHeadPipeline headPipeline = GitLabMergeRequestFields.headPipeline(response, nodePath, node);

        // One REST request per merge request that moved: the closes-issues route is the only place
        // GitLab states the links, and a merge request that did not change did not change them.
        List<GitLabClosingIssueClient.IssueRef> closingIssues = null;
        Integer iid = parseIid(fields.iid());
        if (iid != null && mergeRequestProcessor.closingIssuesStale(project, iid, fields.updatedAt())) {
            closingIssues = closingIssueClient.closesIssues(scopeId, project.getNativeId(), iid);
        }

        var approvalRows = iid != null
                        && syncApprovers != null
                        && "merged".equalsIgnoreCase(fields.state())
                        && !GitLabMergeRequestReadiness.isSettling(fields.detailedMergeStatus())
                ? approvalClient.read(scopeId, project.getNativeId(), iid)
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
        GitLabItemWrite<MergeRequest> write = admission
                .write(
                        read,
                        () -> mergeRequestProcessor.processFromSync(
                                syncData,
                                ProcessingContext.forSync(scopeId, project).withObservedAt(fetchedAt)))
                .orElse(null);
        // A refused merge request is not synced and has no discussions to read: its number holds another one.
        MergeRequest mergeRequest = write instanceof GitLabItemWrite.Stored<MergeRequest> stored ? stored.item() : null;

        boolean discussionsEnded = true;
        // A zero user-note count does not cover system-note history or establish a first whole discussion read.
        // Uses discussion-based sync to preserve thread structure, resolution state, and diff positions.
        if (mergeRequest != null
                && iid != null
                && (!Boolean.TRUE.equals(mergeRequest.getDiscussionsReadWhole())
                        || mergeRequest.hasUnstoredNotes()
                        || readsDiscussions(
                                fields.userNotesCount(),
                                syncApprovers != null && !syncApprovers.isEmpty(),
                                fields.state()))) {
            try {
                discussionsEnded = discussionSyncService
                        .syncDiscussionsForMergeRequest(scopeId, project, mergeRequest, read)
                        .ended();
            } catch (ConcurrencyFailureException incomplete) {
                throw incomplete;
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (Exception e) {
                discussionsEnded = false;
                log.error("Discussion sync failed for MR: context={}", mrContext, e);
            }
        }

        return new MergeRequestRead(mergeRequest != null, discussionsEnded);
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
        Boolean draft = node.get("draft") instanceof Boolean value ? value : null;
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

    private static <T> GitLabListReader.Query<T> listOf(
            Map<String, Object> mergeRequest,
            String projectPath,
            String document,
            String list,
            Function<Map<String, Object>, @Nullable T> entry) {
        return new GitLabListReader.Query<>(
                document,
                Map.of("fullPath", projectPath, "iid", String.valueOf(mergeRequest.get("iid"))),
                "project.mergeRequests.nodes[0]",
                String.valueOf(mergeRequest.get("id")),
                list,
                entry);
    }

    /**
     * The people on the first page of the participants. They only become known users: the merge request stores no
     * participants, and whoever is on a later page is named by their own notes, reviews and commits.
     */
    @SuppressWarnings("unchecked")
    private static @Nullable List<GitLabUserLookup> participants(Map<String, Object> node) {
        if (!(node.get("participants") instanceof Map<?, ?> connection)
                || !(connection.get("nodes") instanceof List<?> people)) return null;
        return ((List<Map<String, Object>>) people)
                .stream().filter(Objects::nonNull).map(GitLabUserLookup::from).toList();
    }
}
