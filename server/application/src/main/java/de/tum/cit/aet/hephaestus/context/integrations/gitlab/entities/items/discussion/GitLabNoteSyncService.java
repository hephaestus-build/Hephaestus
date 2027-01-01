package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/** Syncs the notes of an issue. {@link GitLabDiscussionSyncService} syncs those of a merge request. */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabNoteSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabNoteSyncService.class);

    private static final String GET_ISSUE_NOTES_DOCUMENT = "GetIssueNotes";

    private static final int NOTE_SYNC_PAGE_SIZE = 100;

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabDiscussionWriter writer;
    private final GitLabSyncProperties gitLabProperties;
    private final GitLabProjectAdmission admission;
    private final GitLabIssueRepository issues;

    /** @param ended whether GitLab gave every page */
    public record Sync(int notes, boolean ended) {}

    public int syncNotesForIssue(long scopeId, Project project, GitLabIssue parent) {
        return admission
                .capture(scopeId, project)
                .map(read -> syncNotesForIssue(scopeId, project, parent, read).notes())
                .orElse(0);
    }

    @SuppressWarnings("unchecked")
    public Sync syncNotesForIssue(
            long scopeId, Project project, GitLabIssue parent, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = project.getPathWithNamespace();
        String iidValue = String.valueOf(parent.getIid());
        String notesFieldPath = "project.issue.notes";
        String safeContext = sanitizeForLog(projectPath) + "#" + iidValue;
        int totalSynced = 0;
        int missed = 0;
        int received = 0;
        int internal = 0;
        boolean reachedEnd = false;
        String cursor = null;
        String previousCursor = null;
        int page = 0;
        int reportedTotalCount = -1;

        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
            do {
                if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                    log.warn("Note sync reached max pages: context={}", safeContext);
                    break;
                }

                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("Note sync interrupted: context={}", safeContext);
                    break;
                }

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = GitLabSyncConstants.adaptPageSize(NOTE_SYNC_PAGE_SIZE, remaining);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_ISSUE_NOTES_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", iidValue)
                        .variable("first", pageSize)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "notes for " + safeContext, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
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
                List<ReadNote> notes = nodes.stream().map(ReadNote::from).toList();
                internal += (int) notes.stream().filter(ReadNote::internal).count();
                var stored = admission
                        .write(read, () -> writer.store(notes, parent.getId(), scopeId))
                        .orElse(null);
                if (stored == null) return new Sync(totalSynced, false);
                totalSynced += stored.notes();
                missed += stored.missed();
                received += nodes.size();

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
        } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
            // A local write conflict is not a provider failure; the parent sync aborts on it.
            throw conflict;
        } catch (Exception e) {
            log.error(
                    "Note sync failed: context={}, error={}",
                    safeContext,
                    e.getClass().getSimpleName());
        }

        var unstored = UnstoredNotes.observed(internal > 0, missed > 0);
        if (reachedEnd && received == reportedTotalCount) {
            int count = received;
            admission.runWrite(
                    read,
                    () -> issues.recordDiscussions(
                            parent.getId(),
                            parent.getUserNotesCount(),
                            count,
                            unstored,
                            parent.getDiscussionsUnstoredNotes()));
        } else if (unstored != UnstoredNotes.NONE) {
            admission.runWrite(read, () -> issues.recordUnstoredNote(parent.getId(), unstored));
        }
        if (received < reportedTotalCount)
            log.warn(
                    "Note connection overflow detected: context={}, received={}, reportedCount={}",
                    safeContext,
                    received,
                    reportedTotalCount);
        if (totalSynced > 0) log.debug("Synced {} notes (missed {}): context={}", totalSynced, missed, safeContext);
        return new Sync(totalSynced, reachedEnd);
    }
}
