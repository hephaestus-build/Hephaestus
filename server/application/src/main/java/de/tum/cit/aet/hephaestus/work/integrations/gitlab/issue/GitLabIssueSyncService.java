package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue;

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
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.backfill.BackfillBatchResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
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
 * Service for syncing GitLab issues via GraphQL API.
 * <p>
 * Implements cursor-based pagination with {@code updatedAfter} for incremental sync.
 * Confidential issues are skipped. Per-issue error handling ensures one bad issue
 * doesn't abort the entire sync.
 * <p>
 * Nested collections (labels, assignees) are fetched with overflow detection via
 * {@code count} fields and follow-up pagination when the initial page is insufficient.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabIssueSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabIssueSyncService.class);

    private static final String GET_PROJECT_ISSUES_DOCUMENT = "GetProjectIssues";
    private static final String GET_PROJECT_ISSUES_HISTORICAL_DOCUMENT = "GetProjectIssuesHistorical";
    private static final String GET_ISSUE_LABELS_DOCUMENT = "GetIssueLabels";
    private static final String GET_ISSUE_ASSIGNEES_DOCUMENT = "GetIssueAssignees";

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabIssueProcessor issueProcessor;
    private final GitLabNoteSyncService noteSyncService;
    private final GitLabSyncProperties gitLabProperties;
    private final GitLabProjectAdmission admission;
    private final GitLabReadProgress progress;

    public GitLabIssueSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabIssueProcessor issueProcessor,
            GitLabNoteSyncService noteSyncService,
            GitLabSyncProperties gitLabProperties,
            GitLabProjectAdmission admission,
            GitLabReadProgress progress) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.issueProcessor = issueProcessor;
        this.noteSyncService = noteSyncService;
        this.gitLabProperties = gitLabProperties;
        this.admission = admission;
        this.progress = progress;
    }

    /**
     * Syncs all issues for a repository.
     *
     * @param scopeId      the workspace/scope ID for authentication
     * @param repository   the repository to sync issues for
     * @param updatedAfter optional timestamp for incremental sync (null = full sync)
     * @return sync result indicating completion status and count
     */
    public SyncResult syncIssues(Long scopeId, Repository repository, @Nullable OffsetDateTime updatedAfter) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncIssues(scopeId, repository, updatedAfter, null, read)
                        .result())
                .orElseGet(() -> SyncResult.completed(0));
    }

    /**
     * Syncs the issues updated after {@code updatedAfter}, newest first. A list longer than one run reads stops at
     * the page cap; the result then carries the cursor where the next run resumes it.
     *
     * @param window the cursor and start of the open window, or null to start at the newest issue
     */
    public RecentSyncResult syncIssues(
            Long scopeId,
            Repository repository,
            @Nullable OffsetDateTime updatedAfter,
            @Nullable RecentWindow window,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");

        log.info(
                "Starting issue sync: scopeId={}, projectPath={}, updatedAfter={}",
                scopeId,
                safeProjectPath,
                updatedAfter);

        int totalSynced = 0;
        int totalSkipped = 0;
        Instant runStart = progress.databaseTime();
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
            var retries = new GitLabRetryPage(progress, SyncCursorKind.ISSUE);
            boolean firstRead = true;
            do {
                if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                    log.warn("Reached max pagination pages: scopeId={}, projectPath={}", scopeId, safeProjectPath);
                    capped = true;
                    break;
                }

                // Wait if rate limited
                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("Issue sync interrupted: scopeId={}, projectPath={}", scopeId, safeProjectPath);
                    rateLimitAborted = true;
                    break;
                }

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = GitLabSyncConstants.adaptPageSize(GitLabSyncConstants.ISSUE_SYNC_PAGE_SIZE, remaining);

                var pageRead = admission.renewed(read);
                List<String> numbers = firstRead ? retries.oldest(pageRead, pageSize) : List.of();
                firstRead = false;
                boolean retry = !numbers.isEmpty();

                Instant observedAt = Instant.now();
                ClientGraphQlResponse response;
                try {
                    response = ScmGraphQlRead.execute(client.documentName(GET_PROJECT_ISSUES_DOCUMENT)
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

                var handleResult = responseHandler.handle(response, "issues for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT
                        || !retries.accept(Objects.requireNonNull(response), pageRead, numbers, responseHandler)) {
                    if (retry) continue;
                    errorAborted = true;
                    break;
                }

                // Extract reported total count on first page for post-sync verification
                if (!retry && page == 0) {
                    try {
                        Object countField = Objects.requireNonNull(response)
                                .field("project.issues.count")
                                .getValue();
                        if (countField instanceof Number number) {
                            reportedTotalCount = number.intValue();
                            log.info(
                                    "Issue connection reports count={}, projectPath={}",
                                    reportedTotalCount,
                                    safeProjectPath);
                        }
                    } catch (Exception e) {
                        log.debug("Could not extract issue count: projectPath={}", safeProjectPath);
                    }
                }

                // Extract issues from response using dot-notation paths
                @SuppressWarnings({"unchecked", "rawtypes"})
                List<Map<String, Object>> nodes = (List) Objects.requireNonNull(response)
                        .field("project.issues.nodes")
                        .toEntityList(Map.class);

                if (nodes == null || nodes.isEmpty()) {
                    if (retry) {
                        retries.finishPage(pageRead);
                        continue;
                    }
                    break;
                }

                for (Map<String, Object> issueNode : nodes) {
                    try {
                        var write = processIssueNode(issueNode, repository, scopeId, pageRead, observedAt);
                        // A confidential read also stores its result: it hides an earlier public copy.
                        // A malformed node that the processor skipped proves nothing about its item.
                        if (write instanceof GitLabItemWrite.Stored<?>
                                || (write instanceof GitLabItemWrite.Skipped<?>
                                        && Boolean.TRUE.equals(issueNode.get("confidential"))
                                        && issueNode.get("id") != null)) {
                            retries.stored(issueNode);
                        }
                        if (write instanceof GitLabItemWrite.Stored<?>) {
                            totalSynced++;
                        } else {
                            totalSkipped++;
                        }
                    } catch (ConcurrencyFailureException | SyncRunLostException conflict) {
                        throw conflict;
                    } catch (Exception e) {
                        if (Thread.currentThread().isInterrupted()) throw e;
                        retries.failed(pageRead, issueNode);
                        totalSkipped++;
                        log.warn(
                                "GitLab issue will be read again: projectPath={}, issueId={}, failure={}",
                                safeProjectPath,
                                issueNode.get("iid"),
                                e.getClass().getSimpleName());
                    }
                }

                // Pagination
                retries.finishPage(pageRead);
                if (retry) continue;
                GitLabPageInfo pageInfo = Objects.requireNonNull(response)
                        .field("project.issues.pageInfo")
                        .toEntity(GitLabPageInfo.class);

                if (pageInfo == null || !pageInfo.hasNextPage()) {
                    break;
                }
                cursor = pageInfo.endCursor();
                if (cursor == null) {
                    log.warn(
                            "Pagination cursor is null despite hasNextPage=true: projectPath={}, page={}",
                            safeProjectPath,
                            page);
                    break;
                }
                if (responseHandler.isPaginationLoop(cursor, previousCursor, "issues for " + safeProjectPath, log)) {
                    errorAborted = true;
                    break;
                }
                progress.checkpoint(
                        read,
                        SyncCursorKind.ISSUE,
                        new RecentWindow(cursor, window == null ? runStart : window.startedAt()));
                previousCursor = cursor;
                page++;

                // Throttle between pages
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
            log.error("Issue sync failed: scopeId={}, projectPath={}", scopeId, safeProjectPath, e);
            errorAborted = true;
        }

        // Post-sync overflow detection using reported totalCount
        // A confidential read hides the previous copy and counts as skipped.
        if (reportedTotalCount >= 0 && totalSynced + totalSkipped < reportedTotalCount) {
            log.warn(
                    "Issue connection overflow detected: projectPath={}, synced={}, reportedCount={}. "
                            + "Some issues may not have been fetched.",
                    safeProjectPath,
                    totalSynced,
                    reportedTotalCount);
        }

        SyncResult result;
        if (Thread.currentThread().isInterrupted())
            return new RecentSyncResult(SyncResult.abortedError(totalSynced), null);
        if (!admission.current(read)) return new RecentSyncResult(SyncResult.completed(0), null);
        if (errorAborted) {
            result = SyncResult.abortedError(totalSynced);
        } else if (rateLimitAborted) {
            result = SyncResult.abortedRateLimit(totalSynced);
        } else if (capped) {
            // Not complete: the watermark must not move past the issues this pass did not reach.
            result = SyncResult.abortedError(totalSynced);
        } else {
            result = SyncResult.completed(totalSynced);
        }

        log.info(
                "Completed issue sync: scopeId={}, projectPath={}, status={}, totalSynced={}, reportedCount={}",
                scopeId,
                safeProjectPath,
                result.status(),
                totalSynced,
                reportedTotalCount);

        return new RecentSyncResult(result, capped && !errorAborted && !rateLimitAborted ? cursor : null);
    }

    /**
     * Backfills historical issues for a repository using {@code CREATED_DESC} ordering.
     * Fetches one page of issues at a time, tracking IID range for checkpoint progress, until
     * {@code maxItems} or {@link GitLabSyncConstants#BACKFILL_MAX_PAGES_PER_BATCH} is reached or no page
     * remains. An issue that cannot be stored is counted as skipped, with the cursor of its page.
     *
     * @param scopeId    workspace scope ID
     * @param repository the repository to backfill
     * @param cursor     pagination cursor from a previous batch (null for first batch)
     * @param maxItems   max items to process in this batch
     * @return backfill batch result with IID range and next cursor
     */
    public BackfillBatchResult backfillIssues(
            Long scopeId, Repository repository, @Nullable String cursor, int maxItems) {
        return admission
                .capture(scopeId, repository)
                .map(read -> backfillIssues(scopeId, repository, cursor, maxItems, read))
                .orElseGet(() -> new BackfillBatchResult(0, -1, -1, null, false, false));
    }

    public BackfillBatchResult backfillIssues(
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

        try {
            int remaining = maxItems;
            String currentCursor = cursor;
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
                Instant observedAt = Instant.now();
                ClientGraphQlResponse response =
                        ScmGraphQlRead.execute(client.documentName(GET_PROJECT_ISSUES_HISTORICAL_DOCUMENT)
                                .variable("fullPath", projectPath)
                                .variable("first", pageSize)
                                .variable("after", currentCursor));

                var handleResult = responseHandler.handle(response, "historical issues for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    return BackfillBatchResult.abortedWithError();
                }

                var page = Objects.requireNonNull(response);
                if (!responseHandler.isWholePage(page, "project.issues")) {
                    log.warn("Incomplete historical issue page: project={}", safeProjectPath);
                    return BackfillBatchResult.abortedWithError();
                }

                @SuppressWarnings({"unchecked", "rawtypes"})
                List<Map<String, Object>> nodes =
                        (List) page.field("project.issues.nodes").toEntityList(Map.class);

                for (Map<String, Object> issueNode : nodes) {
                    try {
                        Object iidObj = issueNode.get("iid");
                        if (iidObj != null) {
                            int iid = iidObj instanceof Number n
                                    ? n.intValue()
                                    : Integer.parseInt(String.valueOf(iidObj));
                            minIid = Math.min(minIid, iid);
                            maxIid = Math.max(maxIid, iid);
                        }
                        processIssueNode(issueNode, repository, scopeId, pageRead, observedAt);
                        totalProcessed++;
                    } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                        throw conflict;
                    } catch (Exception e) {
                        if (skipped++ == 0) retryCursor = currentCursor;
                        log.warn(
                                "Error in historical issue backfill: project={}, iid={}",
                                safeProjectPath,
                                issueNode.get("iid"),
                                e);
                    }
                }

                remaining -= nodes.size();

                lastPage = Objects.requireNonNull(
                        page.field("project.issues.pageInfo").toEntity(GitLabPageInfo.class));
                if (!lastPage.hasNextPage()) break;

                String nextCursor = lastPage.endCursor();
                if (nextCursor == null || nextCursor.isBlank()) {
                    log.warn("Historical issue page has no continuation cursor: project={}", safeProjectPath);
                    return BackfillBatchResult.abortedWithError();
                }
                if (responseHandler.isPaginationLoop(
                        nextCursor, currentCursor, "historical issues for " + safeProjectPath, log)) {
                    return BackfillBatchResult.abortedWithError();
                }
                currentCursor = nextCursor;

                Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
            }

            boolean complete = lastPage != null && !lastPage.hasNextPage();
            String resumeCursor = lastPage == null || complete ? null : currentCursor;

            if (totalProcessed > 0) {
                log.info(
                        "Historical issue backfill batch: project={}, processed={}, iidRange=[{},{}]",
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
            log.info("Historical issue backfill interrupted: project={}", safeProjectPath);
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
            log.warn("Historical issue backfill failed: project={}", safeProjectPath, e);
            return BackfillBatchResult.abortedWithError();
        }
    }

    /**
     * Extracts data from GraphQL response node and delegates to the processor.
     * <p>
     * Label and assignee data is extracted here and passed to the processor, which
     * handles persistence within its {@code @Transactional} boundary.
     * <p>
     * When nested collections (labels, assignees) overflow their initial page,
     * follow-up queries are issued to fetch the remaining items.
     *
     * @return the outcome, or {@code null} if the project no longer admits the write
     */
    @SuppressWarnings("unchecked")
    @Nullable
    private GitLabItemWrite<Issue> processIssueNode(
            Map<String, Object> node,
            Repository repository,
            Long scopeId,
            GitLabProjectAdmission.ProjectRead read,
            Instant observedAt) {
        String globalId = (String) node.get("id");
        String iid = String.valueOf(node.get("iid"));
        String issueContext = sanitizeForLog(repository.getNameWithOwner()) + "#" + iid;
        String title = (String) node.get("title");
        String description = (String) node.get("description");
        String state = (String) node.get("state");
        Boolean confidential = (Boolean) node.get("confidential");
        String webUrl = (String) node.get("webUrl");
        String createdAt = node.get("createdAt") != null ? node.get("createdAt").toString() : null;
        String updatedAt = node.get("updatedAt") != null ? node.get("updatedAt").toString() : null;
        String closedAt = node.get("closedAt") != null ? node.get("closedAt").toString() : null;
        Integer userNotesCount =
                node.get("userNotesCount") != null ? ((Number) node.get("userNotesCount")).intValue() : null;
        GitLabMilestoneDTO milestone = GitLabMilestoneDTO.fromGraphQlNode((Map<String, Object>) node.get("milestone"));
        String typeName = (String) node.get("type");
        String closedAsDuplicateOfGid = null;
        Map<String, Object> closedAsDuplicateOf = (Map<String, Object>) node.get("closedAsDuplicateOf");
        if (closedAsDuplicateOf != null) {
            closedAsDuplicateOfGid = (String) closedAsDuplicateOf.get("id");
        }

        // Author
        String authorGlobalId = null,
                authorUsername = null,
                authorName = null,
                authorAvatarUrl = null,
                authorWebUrl = null;
        Boolean authorBot = null;
        Map<String, Object> authorMap = (Map<String, Object>) node.get("author");
        if (authorMap != null) {
            authorGlobalId = (String) authorMap.get("id");
            authorUsername = (String) authorMap.get("username");
            authorName = (String) authorMap.get("name");
            authorAvatarUrl = (String) authorMap.get("avatarUrl");
            authorWebUrl = (String) authorMap.get("webUrl");
            authorBot = GitLabUserLookup.botOf(authorMap);
        }

        // Extract labels (with overflow detection and follow-up pagination)
        List<GitLabIssueProcessor.SyncLabelData> syncLabels = null;
        Map<String, Object> labelsMap = (Map<String, Object>) node.get("labels");
        if (labelsMap != null) {
            List<Map<String, Object>> labelNodes = (List<Map<String, Object>>) labelsMap.get("nodes");
            if (labelNodes != null) {
                syncLabels = new ArrayList<>(labelNodes.size());
                for (Map<String, Object> lbl : labelNodes) {
                    syncLabels.add(new GitLabIssueProcessor.SyncLabelData(
                            (String) lbl.get("id"), (String) lbl.get("title"), (String) lbl.get("color")));
                }
                // Detect nested pagination overflow for labels and fetch remaining if needed
                NestedOverflow overflow = detectNestedOverflow(labelsMap, "labels", labelNodes.size(), issueContext);
                if (overflow.hasOverflow()) {
                    List<GitLabIssueProcessor.SyncLabelData> remaining = fetchRemainingLabels(
                            scopeId, repository.getNameWithOwner(), iid, overflow.endCursor(), issueContext);
                    if (remaining != null) {
                        syncLabels.addAll(remaining);
                    }
                }
            }
        }

        // Extract assignees (with overflow detection and follow-up pagination)
        List<GitLabIssueProcessor.SyncAssigneeData> syncAssignees = null;
        Map<String, Object> assigneesMap = (Map<String, Object>) node.get("assignees");
        if (assigneesMap != null) {
            List<Map<String, Object>> assigneeNodes = (List<Map<String, Object>>) assigneesMap.get("nodes");
            if (assigneeNodes != null) {
                syncAssignees = new ArrayList<>(assigneeNodes.size());
                for (Map<String, Object> a : assigneeNodes) {
                    syncAssignees.add(new GitLabIssueProcessor.SyncAssigneeData(
                            (String) a.get("id"),
                            (String) a.get("username"),
                            (String) a.get("name"),
                            (String) a.get("avatarUrl"),
                            (String) a.get("webUrl"),
                            GitLabUserLookup.botOf(a)));
                }
                // Detect nested pagination overflow for assignees and fetch remaining if needed
                NestedOverflow overflow =
                        detectNestedOverflow(assigneesMap, "assignees", assigneeNodes.size(), issueContext);
                if (overflow.hasOverflow()) {
                    List<GitLabIssueProcessor.SyncAssigneeData> remaining = fetchRemainingAssignees(
                            scopeId, repository.getNameWithOwner(), iid, overflow.endCursor(), issueContext);
                    if (remaining != null) {
                        syncAssignees.addAll(remaining);
                    }
                }
            }
        }

        var syncData = new GitLabIssueProcessor.SyncIssueData(
                globalId,
                iid,
                title,
                description,
                state,
                Boolean.TRUE.equals(confidential),
                webUrl,
                createdAt,
                updatedAt,
                closedAt,
                authorGlobalId,
                authorUsername,
                authorName,
                authorAvatarUrl,
                authorWebUrl,
                authorBot,
                userNotesCount,
                syncLabels,
                syncAssignees,
                milestone,
                typeName,
                closedAsDuplicateOfGid);
        GitLabItemWrite<Issue> write = admission
                .write(
                        read,
                        () -> issueProcessor.processFromSync(
                                syncData,
                                ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITLAB)
                                        .withObservedAt(observedAt)))
                .orElse(null);
        // A refused issue is not synced and has no notes to read: its number holds another issue.
        Issue issue = write instanceof GitLabItemWrite.Stored<Issue> stored ? stored.item() : null;

        // A whole read can clear a previous gap even when the new count is zero.
        if (issue != null && ((userNotesCount != null && userNotesCount > 0) || issue.hasUnstoredNotes())) {
            try {
                noteSyncService.syncNotesForIssue(scopeId, repository, Integer.parseInt(iid), issue, read);
            } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                throw conflict;
            } catch (Exception e) {
                log.error("Note sync failed for issue: context={}", issueContext, e);
            }
        }

        return write;
    }

    // Nested overflow detection and follow-up pagination

    /**
     * Result of checking a nested GraphQL connection for overflow.
     *
     * @param hasOverflow whether more items exist beyond what was fetched
     * @param endCursor   the cursor for fetching the next page (null if no overflow)
     * @param count       the total count reported by the connection (-1 if unavailable)
     */
    private record NestedOverflow(
            boolean hasOverflow, @Nullable String endCursor, int count) {}

    /**
     * Checks if a nested GraphQL connection has more pages than were fetched.
     * Uses both {@code count} and {@code pageInfo.hasNextPage} for detection.
     */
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
                            + "hasNextPage={}, context={}. Will attempt follow-up pagination.",
                    connectionName,
                    fetchedCount,
                    count,
                    hasNextPage,
                    context);
        }

        return new NestedOverflow(overflow, endCursor, count);
    }

    /**
     * Fetches remaining labels for an issue via follow-up paginated queries.
     *
     * @param scopeId     the workspace/scope ID for authentication
     * @param projectPath the full project path
     * @param iid         the issue IID
     * @param afterCursor the cursor from the initial page's endCursor
     * @param context     logging context string
     * @return additional labels fetched, or null on failure
     */
    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabIssueProcessor.SyncLabelData> fetchRemainingLabels(
            Long scopeId, String projectPath, String iid, @Nullable String afterCursor, String context) {
        if (afterCursor == null) {
            log.warn("Cannot fetch remaining labels: endCursor is null, context={}", context);
            return null;
        }

        List<GitLabIssueProcessor.SyncLabelData> allRemaining = new ArrayList<>();
        String cursor = afterCursor;
        String previousLabelCursor = null;
        int followUpPages = 0;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (cursor != null && followUpPages < GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_ISSUE_LABELS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", iid)
                        .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "remaining labels for " + context, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    break;
                }

                // Navigate: project.issues.nodes[0].labels
                @SuppressWarnings("rawtypes")
                List issueNodesRaw = Objects.requireNonNull(response)
                        .field("project.issues.nodes")
                        .toEntityList(Map.class);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> issueNodes = (List<Map<String, Object>>) issueNodesRaw;

                if (issueNodes == null || issueNodes.isEmpty()) {
                    break;
                }

                Map<String, Object> labelsMap =
                        (Map<String, Object>) issueNodes.get(0).get("labels");
                if (labelsMap == null) {
                    break;
                }

                List<Map<String, Object>> labelNodes = (List<Map<String, Object>>) labelsMap.get("nodes");
                if (labelNodes == null || labelNodes.isEmpty()) {
                    break;
                }

                for (Map<String, Object> lbl : labelNodes) {
                    allRemaining.add(new GitLabIssueProcessor.SyncLabelData(
                            (String) lbl.get("id"), (String) lbl.get("title"), (String) lbl.get("color")));
                }

                // Check for more pages
                Map<String, Object> pageInfo = (Map<String, Object>) labelsMap.get("pageInfo");
                if (pageInfo == null || !Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) {
                    break;
                }
                cursor = (String) pageInfo.get("endCursor");
                if (responseHandler.isPaginationLoop(
                        cursor, previousLabelCursor, "remaining labels for " + context, log)) {
                    break;
                }
                previousLabelCursor = cursor;
                followUpPages++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted during label follow-up pagination: context={}", context);
        } catch (Exception e) {
            log.warn("Error during label follow-up pagination: context={}", context, e);
        }

        if (!allRemaining.isEmpty()) {
            log.info("Fetched {} additional labels via follow-up pagination: context={}", allRemaining.size(), context);
        }

        return allRemaining;
    }

    /**
     * Fetches remaining assignees for an issue via follow-up paginated queries.
     *
     * @param scopeId     the workspace/scope ID for authentication
     * @param projectPath the full project path
     * @param iid         the issue IID
     * @param afterCursor the cursor from the initial page's endCursor
     * @param context     logging context string
     * @return additional assignees fetched, or null on failure
     */
    @SuppressWarnings("unchecked")
    @Nullable
    private List<GitLabIssueProcessor.SyncAssigneeData> fetchRemainingAssignees(
            Long scopeId, String projectPath, String iid, @Nullable String afterCursor, String context) {
        if (afterCursor == null) {
            log.warn("Cannot fetch remaining assignees: endCursor is null, context={}", context);
            return null;
        }

        List<GitLabIssueProcessor.SyncAssigneeData> allRemaining = new ArrayList<>();
        String cursor = afterCursor;
        String previousAssigneeCursor = null;
        int followUpPages = 0;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            while (cursor != null && followUpPages < GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);

                ClientGraphQlResponse response =
                        ScmGraphQlRead.execute(client.documentName(GET_ISSUE_ASSIGNEES_DOCUMENT)
                                .variable("fullPath", projectPath)
                                .variable("iid", iid)
                                .variable("first", GitLabSyncConstants.LARGE_PAGE_SIZE)
                                .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "remaining assignees for " + context, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    break;
                }

                // Navigate: project.issues.nodes[0].assignees
                @SuppressWarnings("rawtypes")
                List assigneeIssueNodesRaw = Objects.requireNonNull(response)
                        .field("project.issues.nodes")
                        .toEntityList(Map.class);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> issueNodes = (List<Map<String, Object>>) assigneeIssueNodesRaw;

                if (issueNodes == null || issueNodes.isEmpty()) {
                    break;
                }

                Map<String, Object> assigneesMap =
                        (Map<String, Object>) issueNodes.get(0).get("assignees");
                if (assigneesMap == null) {
                    break;
                }

                List<Map<String, Object>> assigneeNodes = (List<Map<String, Object>>) assigneesMap.get("nodes");
                if (assigneeNodes == null || assigneeNodes.isEmpty()) {
                    break;
                }

                for (Map<String, Object> a : assigneeNodes) {
                    allRemaining.add(new GitLabIssueProcessor.SyncAssigneeData(
                            (String) a.get("id"),
                            (String) a.get("username"),
                            (String) a.get("name"),
                            (String) a.get("avatarUrl"),
                            (String) a.get("webUrl"),
                            GitLabUserLookup.botOf(a)));
                }

                // Check for more pages
                Map<String, Object> pageInfo = (Map<String, Object>) assigneesMap.get("pageInfo");
                if (pageInfo == null || !Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) {
                    break;
                }
                cursor = (String) pageInfo.get("endCursor");
                if (responseHandler.isPaginationLoop(
                        cursor, previousAssigneeCursor, "remaining assignees for " + context, log)) {
                    break;
                }
                previousAssigneeCursor = cursor;
                followUpPages++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted during assignee follow-up pagination: context={}", context);
        } catch (Exception e) {
            log.warn("Error during assignee follow-up pagination: context={}", context, e);
        }

        if (!allRemaining.isEmpty()) {
            log.info(
                    "Fetched {} additional assignees via follow-up pagination: context={}",
                    allRemaining.size(),
                    context);
        }

        return allRemaining;
    }
}
