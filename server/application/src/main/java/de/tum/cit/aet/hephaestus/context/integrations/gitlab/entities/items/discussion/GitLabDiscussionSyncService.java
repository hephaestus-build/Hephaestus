package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource.Outcome;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Reads the discussions of a merge request, for the sync and for a merge request webhook, which carries no state of a
 * discussion: GitLab documents such an event for all discussions becoming resolved, and not for each one resolved or
 * reopened. {@link #readThreadResolutions} reads outside any transaction and {@link #applyThreadResolutions} records it.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabDiscussionSyncService {
    private static final Logger log = LoggerFactory.getLogger(GitLabDiscussionSyncService.class);

    private static final String GET_MR_DISCUSSIONS_DOCUMENT = "GetMergeRequestDiscussions";
    private static final int DISCUSSION_SYNC_PAGE_SIZE = 50;

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabDiscussionWriter writer;
    private final GitLabSyncProperties gitLabProperties;
    private final GitLabProjectAdmission admission;
    private final MergeRequestRepository mergeRequests;

    public record Sync(int notes, ScmDiscussionRead read) {
        /** Whether GitLab gave every page. Hephaestus never stores an internal note or one that it refuses. */
        public boolean ended() {
            return switch (read.outcome()) {
                case WHOLE, INTERNAL_NOTE, NOTE_NOT_STORED -> true;
                case PARTIAL_MORE_PAGES, COUNT_MISMATCH, RATE_LIMITED, PROVIDER_ERROR, NOT_ADMITTED -> false;
            };
        }
    }

    public int syncDiscussionsForMergeRequest(long scopeId, Project project, MergeRequest mergeRequest) {
        return admission
                .capture(scopeId, project)
                .map(read -> syncDiscussionsForMergeRequest(scopeId, project, mergeRequest, read)
                        .notes())
                .orElse(0);
    }

    /**
     * Stores all discussions as the read {@code read} admits it. Whether a discussion is resolved is recorded only when
     * every page was read.
     */
    public Sync syncDiscussionsForMergeRequest(
            long scopeId, Project project, MergeRequest mergeRequest, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = project.getPathWithNamespace();
        int iid = mergeRequest.getIid();
        long nativeId = mergeRequest.getNativeId();
        String safeContext = sanitizeForLog(projectPath) + "!" + iid;
        var coverage = new NoteCoverage();
        List<ReadDiscussion> discussions = new ArrayList<>();
        Instant requestedAt = readStart();
        long connectionId = read.connection().connectionId();
        ScmDiscussionRead pages = readDiscussions(
                scopeId, read.connection().fencingToken(), projectPath, iid, nativeId, safeContext, (nodes, head) -> {
                    for (Map<String, Object> node : nodes) {
                        coverage.observe(node);
                        ReadDiscussion discussion = ReadDiscussion.from(node);
                        if (discussion == null) {
                            coverage.missed++;
                            continue;
                        }
                        discussions.add(discussion);
                        try {
                            var stored = admission.write(
                                    read,
                                    () -> writer.store(discussion, mergeRequest.getId(), scopeId, connectionId, head));
                            if (stored.isEmpty()) {
                                coverage.read = ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
                                continue;
                            }
                            coverage.stored += stored.get().notes();
                            coverage.missed += stored.get().missed();
                        } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                            throw conflict;
                        } catch (Exception e) {
                            log.warn(
                                    "Error processing discussion: context={}, error={}",
                                    safeContext,
                                    e.getClass().getSimpleName());
                            coverage.missed++;
                        }
                    }
                });
        ScmDiscussionRead ended = pages.outcome() == Outcome.WHOLE ? coverage.read : pages;
        boolean whole = ended.outcome() == Outcome.WHOLE;
        var unstored = UnstoredNotes.observed(coverage.internal, coverage.missed > 0);
        boolean recorded = admission
                        .write(
                                read,
                                () -> mergeRequests.recordDiscussions(
                                        mergeRequest.getId(),
                                        whole,
                                        whole || unstored != UnstoredNotes.NONE ? unstored : null,
                                        mergeRequest.getDiscussionsUnstoredNotes()))
                        .orElse(0)
                == 1;
        // The state of a discussion follows a whole read even where the progress of the read was not recorded.
        if (pages.outcome() == Outcome.WHOLE) {
            try {
                admission.runWrite(
                        read,
                        () -> applyThreadResolutions(
                                project, iid, new DiscussionRead(nativeId, requestedAt, discussions)));
            } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                throw conflict;
            } catch (Exception e) {
                log.warn(
                        "Error recording discussion resolution: context={}, error={}",
                        safeContext,
                        e.getClass().getSimpleName());
            }
        }
        if (coverage.stored > 0 || coverage.missed > 0)
            log.info(
                    "Synced discussions: context={}, notes={}, missed={}",
                    safeContext,
                    coverage.stored,
                    coverage.missed);
        if (!recorded) return new Sync(coverage.stored, ScmDiscussionRead.of(Outcome.NOT_ADMITTED));
        return new Sync(coverage.stored, whole ? ScmDiscussionRead.of(outcome(unstored)) : ended);
    }

    static Outcome outcome(UnstoredNotes unstored) {
        return switch (unstored) {
            case NONE -> Outcome.WHOLE;
            case INTERNAL -> Outcome.INTERNAL_NOTE;
            case REFUSED -> Outcome.NOTE_NOT_STORED;
        };
    }

    /** A whole read of a merge request's discussions, begun at {@code requestedAt}. */
    public record DiscussionRead(long nativeId, Instant requestedAt, List<ReadDiscussion> discussions) {}

    /**
     * Reads whether each discussion of a merge request is resolved, and writes nothing.
     *
     * @return the read, or null when GitLab was not read whole to the last page
     */
    public @Nullable DiscussionRead readThreadResolutions(long scopeId, String projectPath, int iid, long nativeId) {
        List<ReadDiscussion> read = new ArrayList<>();
        Instant requestedAt = readStart();
        ScmDiscussionRead pages = readDiscussions(
                scopeId,
                null,
                projectPath,
                iid,
                nativeId,
                sanitizeForLog(projectPath) + "!" + iid,
                (nodes, head) -> nodes.stream()
                        .map(ReadDiscussion::from)
                        .filter(Objects::nonNull)
                        .forEach(read::add));
        return pages.outcome() == Outcome.WHOLE ? new DiscussionRead(nativeId, requestedAt, read) : null;
    }

    /** Records the read, unless a later one was recorded. The caller holds the transaction. */
    public void applyThreadResolutions(Project project, int iid, DiscussionRead read) {
        writer.recordResolutions(project, iid, read.nativeId(), read.requestedAt(), read.discussions());
    }

    /** Now, to the microsecond the database stores, so that a read compares with the one recorded exactly. */
    private static Instant readStart() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    /** Whether a merge request of this project that a read since {@code since} reached is not read whole. */
    public boolean hasUnfinishedReadSince(Project project, Instant since) {
        return mergeRequests.existsUnfinishedDiscussionsSince(project.getId(), since);
    }

    /** A missing note limits evidence independently of the page that the read reached. */
    private static final class NoteCoverage {
        private ScmDiscussionRead read = ScmDiscussionRead.of(Outcome.WHOLE);
        private boolean internal;
        private int stored;
        private int missed;

        void observe(Map<String, Object> discussion) {
            if (!(discussion.get("notes") instanceof Map<?, ?> notes)
                    || !(notes.get("nodes") instanceof List<?> nodes)) {
                read = ScmDiscussionRead.providerError("unreadable discussions.nodes.notes.nodes");
                return;
            }
            for (var node : nodes) {
                if (node instanceof Map<?, ?> note && Boolean.TRUE.equals(note.get("internal"))) internal = true;
            }
            if (read.outcome() != Outcome.WHOLE) return;
            if (!(notes.get("pageInfo") instanceof Map<?, ?> page)
                    || !(page.get("hasNextPage") instanceof Boolean more))
                read = ScmDiscussionRead.providerError("unreadable discussions.nodes.notes.pageInfo.hasNextPage");
            else if (more) read = ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES);
        }
    }

    /** Adds the later pages of a long discussion. If a page is missing, the page mark still says that more follow. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> withAllNotes(HttpGraphQlClient client, Map<String, Object> discussion) {
        if (!(discussion.get("notes") instanceof Map<?, ?> first)
                || !(first.get("nodes") instanceof List<?> rows)
                || rows.isEmpty()
                || !(rows.getFirst() instanceof Map<?, ?> root)
                || !(root.get("id") instanceof String note)
                || !hasMore(first)) return discussion;
        var nodes = new ArrayList<Object>(rows);
        var seen = new HashSet<String>();
        Map<?, ?> last = first;
        while (hasMore(last)
                && last.get("pageInfo") instanceof Map<?, ?> page
                && page.get("endCursor") instanceof String after
                && seen.add(after)) {
            var response = ScmGraphQlRead.execute(client.documentName("GetDiscussionNotes")
                    .variable("note", note)
                    .variable("after", after));
            if (response == null
                    || ScmGraphQlRead.refusal(response) != null
                    || !Objects.equals(
                            discussion.get("id"),
                            response.field("note.discussion.id").getValue())
                    || !(response.field("note.discussion.notes").getValue() instanceof Map<?, ?> next)
                    || !(next.get("nodes") instanceof List<?> more)) break;
            nodes.addAll(more);
            last = next;
        }
        var notes = new HashMap<>((Map<String, Object>) first);
        notes.put("nodes", nodes);
        notes.put("pageInfo", last.get("pageInfo"));
        var whole = new HashMap<>(discussion);
        whole.put("notes", notes);
        return whole;
    }

    private static boolean hasMore(Map<?, ?> notes) {
        return notes.get("pageInfo") instanceof Map<?, ?> page && Boolean.TRUE.equals(page.get("hasNextPage"));
    }

    /**
     * Reads the merge request's discussions page by page, handing each page to {@code onPage}.
     *
     * @return how the read ended, independently of whether each note was stored
     */
    private ScmDiscussionRead readDiscussions(
            Long scopeId,
            @Nullable ConnectionFencingToken grant,
            String projectPath,
            int mrIid,
            long nativeId,
            String safeContext,
            BiConsumer<List<Map<String, Object>>, @Nullable String> onPage) {
        String cursor = null;
        String previousCursor = null;
        int page = 0;

        try {
            HttpGraphQlClient client = grant == null
                    ? graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout())
                    : graphQlClientProvider.forConnection(scopeId, grant, gitLabProperties.graphqlTimeout());
            do {
                if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                    log.warn("Discussion sync reached max pages: context={}", safeContext);
                    return ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES);
                }

                try {
                    graphQlClientProvider.waitIfRateLimitLow(scopeId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("Discussion sync interrupted: context={}", safeContext);
                    return ScmDiscussionRead.providerError("interrupted");
                }

                int remaining = graphQlClientProvider.getRateLimitRemaining(scopeId);
                int pageSize = GitLabSyncConstants.adaptPageSize(DISCUSSION_SYNC_PAGE_SIZE, remaining);

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_MR_DISCUSSIONS_DOCUMENT)
                        .variable("fullPath", projectPath)
                        .variable("iid", String.valueOf(mrIid))
                        .variable("first", pageSize)
                        .variable("after", cursor));

                responseHandler.handle(response, "discussions for " + safeContext, log);
                if (response == null) return ScmDiscussionRead.providerError("no response");
                String refusal = ScmGraphQlRead.refusal(response);
                if (refusal != null) return ScmDiscussionRead.providerError(refusal);

                if (!("gid://gitlab/MergeRequest/" + nativeId)
                        .equals(response.field("project.mergeRequest.id").getValue())) {
                    log.warn("Skipped discussions: reason=unverifiedParent, context={}", safeContext);
                    return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
                }
                String discussionsPath = "project.mergeRequest.discussions";
                if (!responseHandler.isWholePage(response, discussionsPath)) {
                    log.warn("Discussion page not whole: context={}, page={}", safeContext, page);
                    return ScmDiscussionRead.providerError("unreadable discussions.nodes or discussions.pageInfo");
                }

                @SuppressWarnings("rawtypes")
                List nodesRaw = response.field(discussionsPath + ".nodes").toEntityList(Map.class);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> nodes = ((List<Map<String, Object>>) nodesRaw)
                        .stream().map(node -> withAllNotes(client, node)).toList();
                var head = response.field("project.mergeRequest.diffHeadSha");
                onPage.accept(nodes, head.getErrors().isEmpty() && head.getValue() instanceof String sha ? sha : null);

                // Pagination
                GitLabPageInfo pageInfo = Objects.requireNonNull(
                        response.field(discussionsPath + ".pageInfo").toEntity(GitLabPageInfo.class));
                if (!pageInfo.hasNextPage()) {
                    return ScmDiscussionRead.of(Outcome.WHOLE);
                }
                cursor = pageInfo.endCursor();
                if (cursor == null) {
                    log.warn("Discussion pagination cursor null despite hasNextPage=true: context={}", safeContext);
                    return ScmDiscussionRead.providerError("no discussions.pageInfo.endCursor");
                }
                if (responseHandler.isPaginationLoop(cursor, previousCursor, "discussions for " + safeContext, log)) {
                    return ScmDiscussionRead.providerError("repeated discussions.pageInfo.endCursor");
                }
                previousCursor = cursor;
                page++;

                try {
                    Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return ScmDiscussionRead.providerError("interrupted");
                }
            } while (true);
        } catch (ProviderReply.ThrottleException throttle) {
            return ScmDiscussionRead.failed(throttle);
        } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
            // A page's local write conflict is not a provider failure; the parent sync aborts on it.
            throw conflict;
        } catch (Exception e) {
            log.error(
                    "Discussion sync failed: context={}, error={}",
                    safeContext,
                    e.getClass().getSimpleName());
            return ScmDiscussionRead.failed(e);
        }
    }
}
