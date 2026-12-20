package de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment;

import static de.tum.cit.aet.hephaestus.core.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.integration.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabProjectAdmission;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Syncs GitLab notes (comments) via GraphQL API. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabNoteSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabNoteSyncService.class);

    private static final String GET_ISSUE_NOTES_DOCUMENT = "GetIssueNotes";

    private static final int NOTE_SYNC_PAGE_SIZE = 100;

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabIssueCommentProcessor issueCommentProcessor;
    private final GitLabProperties gitLabProperties;
    private final TransactionTemplate transactions;
    private final GitLabProjectAdmission admission;
    private final IssueRepository issues;

    public GitLabNoteSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabIssueCommentProcessor issueCommentProcessor,
            GitLabProperties gitLabProperties,
            TransactionTemplate transactions,
            GitLabProjectAdmission admission,
            IssueRepository issues) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.issueCommentProcessor = issueCommentProcessor;
        this.gitLabProperties = gitLabProperties;
        this.transactions = transactions;
        this.admission = admission;
        this.issues = issues;
    }

    public int syncNotesForIssue(Long scopeId, Repository repository, int issueIid, Issue parent) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncNotesForIssue(scopeId, repository, issueIid, parent, read))
                .orElse(0);
    }

    public int syncNotesForIssue(
            Long scopeId, Repository repository, int issueIid, Issue parent, GitLabProjectAdmission.ProjectRead read) {
        return syncNotes(
                scopeId,
                repository,
                GET_ISSUE_NOTES_DOCUMENT,
                "iid",
                String.valueOf(issueIid),
                "project.issue.notes",
                parent,
                read);
    }

    @SuppressWarnings("unchecked")
    private int syncNotes(
            Long scopeId,
            Repository repository,
            String documentName,
            String iidVariableName,
            String iidValue,
            String notesFieldPath,
            Issue parent,
            GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        String safeContext = sanitizeForLog(projectPath) + "#" + iidValue;
        Long providerId = Objects.requireNonNull(
                repository.getProvider() != null
                        ? Objects.requireNonNull(repository.getProvider().getId())
                        : null);

        if (providerId == null) {
            log.warn("Skipping note sync: reason=nullProviderId, context={}", safeContext);
            return 0;
        }

        int totalSynced = 0;
        int totalSkipped = 0;
        int internal = 0;
        boolean reachedEnd = false;
        String cursor = null;
        String previousCursor = null;
        int page = 0;
        int reportedTotalCount = -1;

        try {
            do {
                if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                    log.warn("Note sync reached max pages: context={}", safeContext);
                    break;
                }

                graphQlClientProvider.acquirePermission();

                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("Note sync interrupted: context={}", safeContext);
                    break;
                }

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = GitLabSyncConstants.adaptPageSize(NOTE_SYNC_PAGE_SIZE, remaining);

                HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(
                        client.documentName(documentName)
                                .variable("fullPath", projectPath)
                                .variable(iidVariableName, iidValue)
                                .variable("first", pageSize)
                                .variable("after", cursor),
                        gitLabProperties.graphqlTimeout());

                var handleResult = responseHandler.handle(response, "notes for " + safeContext, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.RETRY) {
                    continue;
                }
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    graphQlClientProvider.recordFailure(
                            new GitLabSyncException("Invalid GraphQL response: context=" + safeContext));
                    break;
                }

                if (response == null
                        || !response.getErrors().isEmpty()
                        || !responseHandler.isWholePage(response, notesFieldPath)) break;
                if (!("gid://gitlab/Issue/" + parent.getNativeId())
                        .equals(response.field("project.issue.id").getValue())) {
                    log.warn("Skipped issue notes: reason=unverifiedParent, context={}", safeContext);
                    break;
                }
                graphQlClientProvider.recordSuccess();

                if (page == 0) {
                    try {
                        Object countField =
                                response.field(notesFieldPath + ".count").getValue();
                        if (countField instanceof Number number) {
                            reportedTotalCount = number.intValue();
                        }
                    } catch (Exception e) {
                        log.debug("Could not extract note count: context={}", safeContext);
                    }
                }

                @SuppressWarnings("rawtypes")
                List nodesRaw = response.field(notesFieldPath + ".nodes").toEntityList(Map.class);
                List<Map<String, Object>> nodes = (List<Map<String, Object>>) nodesRaw;

                if (nodes == null) break;
                for (var node : nodes) {
                    if (Boolean.TRUE.equals(node.get("internal"))) internal++;
                }

                int synced = Objects.requireNonNull(transactions.execute(status -> {
                    if (!admission.hold(read)) return -1;
                    int count = 0;
                    for (Map<String, Object> noteNode : nodes) {
                        if (processNoteNode(noteNode, parent, providerId, scopeId)) {
                            count++;
                        }
                    }
                    return count;
                }));
                if (synced < 0) return totalSynced;
                totalSynced += synced;
                totalSkipped += nodes.size() - synced;

                // Pagination
                GitLabPageInfo pageInfo =
                        response.field(notesFieldPath + ".pageInfo").toEntity(GitLabPageInfo.class);

                if (pageInfo == null) break;
                if (!pageInfo.hasNextPage()) {
                    reachedEnd = true;
                    break;
                }
                cursor = pageInfo.endCursor();
                if (cursor == null) {
                    log.warn("Note pagination cursor null despite hasNextPage=true: context={}", safeContext);
                    break;
                }
                if (responseHandler.isPaginationLoop(cursor, previousCursor, "notes for " + safeContext, log)) {
                    break;
                }
                previousCursor = cursor;
                page++;

                try {
                    Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } while (true);
        } catch (ConcurrencyFailureException conflict) {
            // A local write conflict is not a provider failure; the parent sync aborts on it.
            throw conflict;
        } catch (Exception e) {
            graphQlClientProvider.recordFailure(e);
            log.error(
                    "Note sync failed: context={}, error={}",
                    safeContext,
                    e.getClass().getSimpleName());
        }

        var unstored = UnstoredNotes.observed(internal > 0, totalSkipped > internal);
        int received = totalSynced + totalSkipped;
        if (reachedEnd && received == reportedTotalCount) {
            admission.runWrite(
                    read,
                    () -> issues.recordIssueDiscussion(
                            scopeId,
                            Objects.requireNonNull(parent.getId()),
                            parent.getCommentsCount(),
                            received,
                            unstored,
                            parent.getDiscussionUnstoredNotes()));
        } else if (unstored != UnstoredNotes.NONE) {
            admission.runWrite(
                    read, () -> issues.recordUnstoredNote(scopeId, Objects.requireNonNull(parent.getId()), unstored));
        }

        if (reportedTotalCount >= 0 && totalSynced + totalSkipped < reportedTotalCount) {
            log.warn(
                    "Note connection overflow detected: context={}, synced={}, skipped={}, reportedCount={}",
                    safeContext,
                    totalSynced,
                    totalSkipped,
                    reportedTotalCount);
        }

        if (totalSynced > 0) {
            log.debug("Synced {} notes (skipped {}): context={}", totalSynced, totalSkipped, safeContext);
        }

        return totalSynced;
    }

    @SuppressWarnings("unchecked")
    public boolean processNoteNode(Map<String, Object> node, Issue parent, Long providerId, Long scopeId) {
        // Skip system-generated notes
        if (Boolean.TRUE.equals(node.get("system"))) {
            return false;
        }

        // Skip internal/confidential notes
        if (Boolean.TRUE.equals(node.get("internal"))) {
            return false;
        }

        // Note: Diff notes for MRs are now handled by GitLabDiscussionSyncService
        // which preserves thread structure. This method is only called for issue notes.
        if (node.get("position") != null) {
            log.debug("Skipping diff note in flat note sync: id={}", node.get("id"));
            return false;
        }

        String globalId = (String) node.get("id");
        if (globalId == null) {
            return false;
        }

        long noteId = GitLabSyncConstants.extractNumericId(globalId);
        String body = (String) node.get("body");
        String url = (String) node.get("url");
        String createdAt = node.get("createdAt") != null ? node.get("createdAt").toString() : null;
        String updatedAt = node.get("updatedAt") != null ? node.get("updatedAt").toString() : null;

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

        var syncData = new GitLabIssueCommentProcessor.SyncNoteData(
                noteId,
                body,
                url,
                authorGlobalId,
                authorUsername,
                authorName,
                authorAvatarUrl,
                authorWebUrl,
                authorBot,
                createdAt,
                updatedAt);

        // Handled, not skipped: the writer withholds an erased person's note.
        return issueCommentProcessor.processFromSync(syncData, parent, providerId, scopeId) != null
                || issueCommentProcessor.isErasedAuthor(syncData, providerId);
    }
}
