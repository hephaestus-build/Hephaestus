package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabRetryPage;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.SyncLabelData;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.backfill.BackfillBatchResult;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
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
 * Service for syncing GitLab issues via GraphQL API.
 * <p>
 * Implements cursor-based pagination with {@code updatedAfter} for incremental sync.
 * Confidential issues are skipped. Per-issue error handling ensures one bad issue
 * doesn't abort the entire sync.
 * <p>
 * {@link GitLabListReader} reads the labels and assignees beyond the first page.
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
    private final GitLabListReader lists;

    public GitLabIssueSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabIssueProcessor issueProcessor,
            GitLabNoteSyncService noteSyncService,
            GitLabSyncProperties gitLabProperties,
            GitLabProjectAdmission admission,
            GitLabReadProgress progress,
            GitLabListReader lists) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.issueProcessor = issueProcessor;
        this.noteSyncService = noteSyncService;
        this.gitLabProperties = gitLabProperties;
        this.admission = admission;
        this.progress = progress;
        this.lists = lists;
    }

    /**
     * Syncs all issues for a repository.
     *
     * @param scopeId      the workspace/scope ID for authentication
     * @param repository   the repository to sync issues for
     * @param updatedAfter optional timestamp for incremental sync (null = full sync)
     * @return sync result indicating completion status and count
     */
    public SyncResult syncIssues(Long scopeId, Project repository, @Nullable OffsetDateTime updatedAfter) {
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
            Project repository,
            @Nullable OffsetDateTime updatedAfter,
            @Nullable RecentWindow window,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getPathWithNamespace();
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
            var retries = new GitLabRetryPage(progress, SyncCursorKind.ISSUE, runStart);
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
                List<String> numbers = retries.oldest(pageRead, pageSize);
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
                } catch (CancellationException cancelled) {
                    throw cancelled;
                } catch (RuntimeException failure) {
                    if (!retry || Thread.currentThread().isInterrupted()) throw failure;
                    log.warn(
                            "Could not read the previous failures: projectPath={}, error={}",
                            safeProjectPath,
                            failure.getClass().getSimpleName());
                    retries.stop();
                    continue;
                }

                var handleResult = responseHandler.handle(response, "issues for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT
                        || !retries.accept(Objects.requireNonNull(response), pageRead, numbers, responseHandler)) {
                    if (retry) {
                        retries.stop();
                        continue;
                    }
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
                    } catch (CancellationException cancelled) {
                        throw cancelled;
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

                for (int index = 0; index < nodes.size(); index++) {
                    Map<String, Object> issueNode = nodes.get(index);
                    try {
                        var issueRead = processIssueNode(
                                response,
                                "project.issues.nodes[" + index + "]",
                                issueNode,
                                repository,
                                scopeId,
                                pageRead,
                                observedAt);
                        // A confidential read also stores its result: it hides an earlier public copy.
                        // A malformed node that the processor skipped proves nothing about its item.
                        // An issue whose notes GitLab did not give keeps waiting if it waited before.
                        var write = issueRead.write();
                        if ((write instanceof GitLabItemWrite.Stored<?> && issueRead.notesEnded())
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
                    } catch (CancellationException cancelled) {
                        throw cancelled;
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
        } catch (CancellationException cancelled) {
            throw cancelled;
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
    public BackfillBatchResult backfillIssues(Long scopeId, Project repository, @Nullable String cursor, int maxItems) {
        return admission
                .capture(scopeId, repository)
                .map(read -> backfillIssues(scopeId, repository, cursor, maxItems, read))
                .orElseGet(() -> new BackfillBatchResult(0, -1, -1, null, false, false));
    }

    public BackfillBatchResult backfillIssues(
            Long scopeId,
            Project repository,
            @Nullable String cursor,
            int maxItems,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getPathWithNamespace();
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

                for (int index = 0; index < nodes.size(); index++) {
                    Map<String, Object> issueNode = nodes.get(index);
                    try {
                        Object iidObj = issueNode.get("iid");
                        if (iidObj != null) {
                            int iid = iidObj instanceof Number n
                                    ? n.intValue()
                                    : Integer.parseInt(String.valueOf(iidObj));
                            minIid = Math.min(minIid, iid);
                            maxIid = Math.max(maxIid, iid);
                        }
                        processIssueNode(
                                page,
                                "project.issues.nodes[" + index + "]",
                                issueNode,
                                repository,
                                scopeId,
                                pageRead,
                                observedAt);
                        totalProcessed++;
                    } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                        throw conflict;
                    } catch (CancellationException cancelled) {
                        throw cancelled;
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
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (Exception e) {
            log.warn("Historical issue backfill failed: project={}", safeProjectPath, e);
            return BackfillBatchResult.abortedWithError();
        }
    }

    /**
     * @param write the outcome, or {@code null} if the project no longer admits the write
     * @param notesEnded whether no note of the issue is left to read
     */
    private record IssueRead(@Nullable GitLabItemWrite<GitLabIssue> write, boolean notesEnded) {}

    /**
     * Extracts data from GraphQL response node and delegates to the processor.
     * <p>
     * Label and assignee data is extracted here and passed to the processor, which
     * handles persistence within its {@code @Transactional} boundary.
     * <p>
     * A label or assignee list that could not be read to its end is handed on as null, which leaves the stored one.
     */
    @SuppressWarnings("unchecked")
    private IssueRead processIssueNode(
            ClientGraphQlResponse response,
            String nodePath,
            Map<String, Object> node,
            Project repository,
            Long scopeId,
            GitLabProjectAdmission.ProjectRead read,
            Instant observedAt) {
        String globalId = (String) node.get("id");
        String iid = String.valueOf(node.get("iid"));
        String issueContext = sanitizeForLog(repository.getPathWithNamespace()) + "#" + iid;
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

        List<SyncLabelData> syncLabels = GitLabListReader.wholeOrNull(lists.startingWith(
                response,
                nodePath,
                scopeId,
                listOf(node, repository, GET_ISSUE_LABELS_DOCUMENT, "labels", SyncLabelData::from)));
        List<GitLabUserLookup> syncAssignees = GitLabListReader.wholeOrNull(lists.startingWith(
                response,
                nodePath,
                scopeId,
                listOf(node, repository, GET_ISSUE_ASSIGNEES_DOCUMENT, "assignees", GitLabUserLookup::from)));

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
        GitLabItemWrite<GitLabIssue> write = admission
                .write(
                        read,
                        () -> issueProcessor.processFromSync(
                                syncData,
                                ProcessingContext.forSync(scopeId, repository).withObservedAt(observedAt)))
                .orElse(null);
        // A refused issue is not synced and has no notes to read: its number holds another issue.
        GitLabIssue issue = write instanceof GitLabItemWrite.Stored<GitLabIssue> stored ? stored.item() : null;

        boolean notesEnded = userNotesCount != null;
        // A whole read can clear a previous gap even when the new count is zero.
        if (issue != null && ((userNotesCount != null && userNotesCount > 0) || issue.hasUnstoredNotes())) {
            try {
                notesEnded = noteSyncService
                        .syncNotesForIssue(scopeId, repository, issue, read)
                        .ended();
            } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                throw conflict;
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (Exception e) {
                notesEnded = false;
                log.error("Note sync failed for issue: context={}", issueContext, e);
            }
        }

        return new IssueRead(write, notesEnded);
    }

    private static <T> GitLabListReader.Query<T> listOf(
            Map<String, Object> issue,
            Project repository,
            String document,
            String list,
            Function<Map<String, Object>, @Nullable T> entry) {
        return new GitLabListReader.Query<>(
                document,
                Map.of("fullPath", repository.getPathWithNamespace(), "iid", String.valueOf(issue.get("iid"))),
                "project.issues.nodes[0]",
                String.valueOf(issue.get("id")),
                list,
                entry);
    }
}
