package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabFieldUtils;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.RefusedReviewRetry;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Syncs GitLab merge request discussions via GraphQL API.
 * <p>
 * Unlike the flat note-based sync in {@link de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabNoteSyncService},
 * this service fetches <b>discussions</b> which preserve:
 * <ul>
 *   <li>Thread structure (discussion = thread of related notes)</li>
 *   <li>Resolution state ({@code resolved}, {@code resolvedBy})</li>
 *   <li>Diff position data ({@code filePath}, {@code newLine}, {@code oldLine}, {@code diffRefs})</li>
 * </ul>
 * <p>
 * Routing logic:
 * <ul>
 *   <li>Discussions where any note has {@code position != null} &rarr; {@link PullRequestReviewThread} + {@link PullRequestReviewComment}</li>
 *   <li>General discussions (no position) &rarr; {@link de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment} (via existing processor)</li>
 * </ul>
 * <p>
 * The same read also serves a merge request webhook, which carries no discussion state; GitLab documents such
 * an event for all threads becoming resolved, and not for every single thread resolved or reopened.
 * {@link #readThreadResolutions} reads outside any transaction and {@link #applyThreadResolutions} records it. A
 * thread's stored resolution is as current as the last whole read of the merge request's discussions, from a
 * webhook or the sync.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabDiscussionSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabDiscussionSyncService.class);

    private static final String GET_MR_DISCUSSIONS_DOCUMENT = "GetMergeRequestDiscussions";
    private static final int DISCUSSION_SYNC_PAGE_SIZE = 50;

    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabPullRequestReviewThreadProcessor threadProcessor;
    private final GitLabPullRequestReviewCommentProcessor reviewCommentProcessor;
    private final GitLabIssueCommentProcessor issueCommentProcessor;
    private final GitLabReviewReconciler reviewReconciler;
    private final GitLabSyncProperties gitLabProperties;
    private final GitLabProjectAdmission admission;
    private final PullRequestRepository pullRequests;

    public GitLabDiscussionSyncService(
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabPullRequestReviewThreadProcessor threadProcessor,
            GitLabPullRequestReviewCommentProcessor reviewCommentProcessor,
            GitLabIssueCommentProcessor issueCommentProcessor,
            GitLabReviewReconciler reviewReconciler,
            GitLabSyncProperties gitLabProperties,
            GitLabProjectAdmission admission,
            PullRequestRepository pullRequests) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.threadProcessor = threadProcessor;
        this.reviewCommentProcessor = reviewCommentProcessor;
        this.issueCommentProcessor = issueCommentProcessor;
        this.reviewReconciler = reviewReconciler;
        this.gitLabProperties = gitLabProperties;
        this.admission = admission;
        this.pullRequests = pullRequests;
    }

    /**
     * Syncs all discussions for a merge request, routing diff discussions to review
     * threads/comments and general discussions to issue comments. The threads' resolution is recorded only when every
     * page was read ({@link #applyThreadResolutions}).
     *
     * @param scopeId the scope ID for rate limiting
     * @param repository the repository entity
     * @param mrIid the merge request IID (internal ID)
     * @param pr the parent PullRequest entity
     * @return total number of notes synced (diff + general)
     */
    public int syncDiscussionsForMergeRequest(Long scopeId, Repository repository, int mrIid, PullRequest pr) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncDiscussionsForMergeRequest(scopeId, repository, mrIid, pr, read)
                        .notes())
                .orElse(0);
    }

    public record Sync(int notes, ScmDiscussionRead read) {}

    /**
     * Syncs all discussions as the read {@code read} admits it.
     *
     * @throws RefusedReviewRetry.Failed after the whole read, if the second attempt of a discussion failed. The other
     *     discussions are stored, and the merge request's row records the missing notes.
     */
    public Sync syncDiscussionsForMergeRequest(
            Long scopeId, Repository repository, int mrIid, PullRequest pr, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getNameWithOwner();
        String safeContext = sanitizeForLog(projectPath) + "!" + mrIid;
        Long providerId = repository.getProviderId();

        List<ThreadResolution> resolutions = new ArrayList<>();
        // diff notes, general notes, skipped
        int[] totals = new int[3];
        Instant requestedAt = readStart();
        var notes = new NoteCoverage();
        var nativeId = pr.getNativeId();
        ScmDiscussionRead pages = readDiscussions(
                scopeId, read.connection().fencingToken(), projectPath, mrIid, nativeId, safeContext, (nodes, head) -> {
                    for (Map<String, Object> discussionNode : nodes) {
                        notes.observe(discussionNode);
                        ThreadResolution resolution = threadResolution(discussionNode);
                        if (resolution != null) {
                            resolutions.add(resolution);
                        }
                        try {
                            var stored = RefusedReviewRetry.run(() -> admission.write(
                                    read,
                                    () -> processDiscussion(
                                            discussionNode,
                                            pr,
                                            repository,
                                            providerId,
                                            scopeId,
                                            read.connection().connectionId(),
                                            head)));
                            if (stored.isEmpty()) {
                                notes.read = ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
                                continue;
                            }
                            int[] result = stored.get();
                            totals[0] += result[0];
                            totals[1] += result[1];
                            totals[2] += result[2];
                            if (result[2] > 0) notes.refused = true;
                        } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                            throw conflict;
                        } catch (Exception e) {
                            log.warn(
                                    "Error processing discussion: context={}, error={}",
                                    safeContext,
                                    e.getClass().getSimpleName());
                            totals[2]++;
                            notes.refused = true;
                            if (e instanceof RefusedReviewRetry.Failed failed) notes.retryFailed = failed;
                        }
                    }
                });
        ScmDiscussionRead ended = pages.outcome() == Outcome.WHOLE ? notes.read : pages;
        boolean whole = ended.outcome() == Outcome.WHOLE;
        var unstored = UnstoredNotes.observed(notes.internal, notes.refused);
        boolean recorded = admission
                        .write(
                                read,
                                () -> pullRequests.recordMergeRequestDiscussion(
                                        scopeId,
                                        Objects.requireNonNull(pr.getId()),
                                        whole,
                                        whole || unstored != UnstoredNotes.NONE ? unstored : null,
                                        pr.getDiscussionUnstoredNotes()))
                        .orElse(0)
                == 1;
        // Thread state follows a whole read even where the read-progress row was not updated.
        if (pages.outcome() == Outcome.WHOLE) {
            try {
                admission.runWrite(
                        read,
                        () -> applyThreadResolutions(
                                repository, mrIid, new DiscussionRead(nativeId, requestedAt, resolutions), scopeId));
            } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                throw conflict;
            } catch (Exception e) {
                log.warn(
                        "Error recording discussion resolution: context={}, error={}",
                        safeContext,
                        e.getClass().getSimpleName());
            }
        }
        int totalDiffNotes = totals[0];
        int totalGeneralNotes = totals[1];
        int totalSkipped = totals[2];

        int totalSynced = totalDiffNotes + totalGeneralNotes;
        if (totalSynced > 0 || totalSkipped > 0) {
            log.info(
                    "Synced discussions: context={}, diffNotes={}, generalNotes={}, skipped={}",
                    safeContext,
                    totalDiffNotes,
                    totalGeneralNotes,
                    totalSkipped);
        }

        if (!recorded) return new Sync(totalSynced, ScmDiscussionRead.of(Outcome.NOT_ADMITTED));
        if (notes.retryFailed != null) throw notes.retryFailed;
        return new Sync(totalSynced, whole ? ScmDiscussionRead.of(Outcome.forNotes(unstored)) : ended);
    }

    /**
     * What a read of a diff discussion said: its thread, whose resolution is null where the read did not state it, who
     * resolved it, and its comments.
     */
    public record ThreadResolution(
            GitLabPullRequestReviewThreadProcessor.ThreadData thread,
            @Nullable GitLabUserLookup resolvedBy,
            List<DiscussionComment> comments) {}

    /** A comment of a read discussion; its author is null where the read names nobody. */
    public record DiscussionComment(
            @Nullable String globalId, @Nullable GitLabUserLookup author) {}

    /** A whole read of a merge request's diff discussions, begun at {@code requestedAt}. */
    public record DiscussionRead(long nativeId, Instant requestedAt, List<ThreadResolution> threads) {}

    /**
     * Reads whether each diff discussion of a merge request is resolved, and writes nothing.
     *
     * @return the read, or null when GitLab was not read whole to the last page
     */
    public @Nullable DiscussionRead readThreadResolutions(Long scopeId, String projectPath, int mrIid, long nativeId) {
        String safeContext = sanitizeForLog(projectPath) + "!" + mrIid;
        List<ThreadResolution> read = new ArrayList<>();
        Instant requestedAt = readStart();
        ScmDiscussionRead pages =
                readDiscussions(scopeId, null, projectPath, mrIid, nativeId, safeContext, (nodes, head) -> {
                    for (Map<String, Object> discussionNode : nodes) {
                        ThreadResolution resolution = threadResolution(discussionNode);
                        if (resolution != null) {
                            read.add(resolution);
                        }
                    }
                });
        return pages.outcome() == Outcome.WHOLE ? new DiscussionRead(nativeId, requestedAt, read) : null;
    }

    /**
     * Records on the stored threads of merge request {@code iid} the resolution {@code read} found, through
     * {@link GitLabPullRequestReviewThreadProcessor#applyDiscussionRead}: not where a later read was recorded, and not
     * for a thread whose resolution the read did not state.
     */
    public void applyThreadResolutions(Repository repository, int iid, DiscussionRead read, Long scopeId) {
        threadProcessor.applyDiscussionRead(
                repository,
                iid,
                read.nativeId(),
                read.requestedAt(),
                () -> withResolvers(read.threads(), repository),
                scopeId);
    }

    /** The threads that a read records, with the user who resolved each one where that is known. Writes those users. */
    private List<GitLabPullRequestReviewThreadProcessor.ThreadData> withResolvers(
            List<ThreadResolution> read, Repository repository) {
        Long providerId = repository.getProviderId();
        List<GitLabPullRequestReviewThreadProcessor.ThreadData> threads = new ArrayList<>();
        for (ThreadResolution thread : read) {
            // Applying a read creates a discussion's thread when none is stored; a discussion whose comments are all
            // an erased person's or deleted has none.
            if (hasNoStoredComment(thread.comments(), repository)) continue;
            GitLabUserLookup resolvedBy = thread.resolvedBy();
            // An erased resolver is linked to nothing again (#6188).
            User resolver = Boolean.TRUE.equals(thread.thread().resolved())
                            && resolvedBy != null
                            && !issueCommentProcessor.isErased(resolvedBy, providerId)
                    ? issueCommentProcessor.findOrCreateUser(resolvedBy, providerId)
                    : null;
            threads.add(thread.thread().withResolvedBy(resolver));
        }
        return threads;
    }

    /** Now, to the microsecond the database stores, so that a read compares with the one recorded exactly. */
    private static Instant readStart() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * A diff discussion's thread as its node states it: the resolution, and the position of its first note that has
     * one (a reply can omit its own), with no resolver, which only a transaction may look up.
     */
    @SuppressWarnings("unchecked")
    private static GitLabPullRequestReviewThreadProcessor.ThreadData threadData(
            String discussionGlobalId,
            @Nullable Boolean resolved,
            Map<String, Object> discussionNode,
            List<Map<String, Object>> noteNodes) {
        Map<String, Object> rootNote = findRootDiffNote(noteNodes);
        Map<String, Object> rootPosition = rootNote != null ? (Map<String, Object>) rootNote.get("position") : null;

        String filePath = null;
        Integer newLine = null;
        Integer oldLine = null;
        String headSha = null;
        String baseSha = null;
        PullRequestReviewComment.Side threadSide = null;
        Boolean outdated = null;

        if (rootPosition != null) {
            String np = (String) rootPosition.get("newPath");
            String op = (String) rootPosition.get("oldPath");
            String fp = (String) rootPosition.get("filePath");
            filePath = np != null ? np : (op != null ? op : fp);
            newLine = GitLabFieldUtils.toInteger(rootPosition.get("newLine"));
            oldLine = GitLabFieldUtils.toInteger(rootPosition.get("oldLine"));
            threadSide = GitLabPullRequestReviewCommentProcessor.deriveSide(newLine, oldLine);

            Map<String, Object> diffRefs = (Map<String, Object>) rootPosition.get("diffRefs");
            if (diffRefs != null) {
                headSha = (String) diffRefs.get("headSha");
                baseSha = (String) diffRefs.get("baseSha");
                if (baseSha == null) {
                    baseSha = (String) diffRefs.get("startSha");
                }
            }

            // Infer the "outdated" state that GitLab reports for discussions whose diff
            // anchor has been dropped by a later push. A text-position note with a non-null
            // file path but no newLine/oldLine is GitLab's signal that the referenced hunk
            // no longer exists in the head diff — i.e. the discussion is outdated.
            String positionType = (String) rootPosition.get("positionType");
            if ("text".equals(positionType) && filePath != null) {
                outdated = newLine == null && oldLine == null;
            }
        }

        Object resolvedAt = discussionNode.get("resolvedAt");
        return new GitLabPullRequestReviewThreadProcessor.ThreadData(
                discussionGlobalId,
                resolved,
                null,
                filePath,
                newLine,
                oldLine,
                threadSide,
                headSha,
                baseSha,
                outdated,
                parseTimestamp((String) noteNodes.get(0).get("createdAt")),
                parseTimestamp(resolvedAt == null ? null : resolvedAt.toString()));
    }

    /** Whether a merge request of this repository that a read since {@code since} reached is not read whole. */
    public boolean hasUnfinishedReadSince(long workspaceId, Repository repository, Instant since) {
        return pullRequests.existsUnfinishedDiscussionReadSince(
                workspaceId, Objects.requireNonNull(repository.getId()), since);
    }

    private static CommentRead commentRead(Map<String, Object> note, @Nullable String head, long connectionId) {
        return new CommentRead(
                head,
                Boolean.FALSE.equals(note.get("internal")) && Boolean.FALSE.equals(note.get("system")),
                connectionId);
    }

    /** A missing note limits evidence independently of the page that the read reached. */
    private static final class NoteCoverage {
        private ScmDiscussionRead read = ScmDiscussionRead.of(Outcome.WHOLE);
        private boolean internal;
        private boolean refused;
        private RefusedReviewRetry.@Nullable Failed retryFailed;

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

    /** The resolution a diff discussion's node states; null for a discussion that is not on the diff. */
    @SuppressWarnings("unchecked")
    private static @Nullable ThreadResolution threadResolution(Map<String, Object> discussionNode) {
        String id = discussionNode.get("id") instanceof String value ? value : null;
        Map<String, Object> notes = (Map<String, Object>) discussionNode.get("notes");
        List<Map<String, Object>> noteNodes = notes == null ? null : (List<Map<String, Object>>) notes.get("nodes");
        if (id == null || noteNodes == null || noteNodes.stream().noneMatch(note -> note.get("position") != null)) {
            return null;
        }
        Boolean resolved = discussionNode.get("resolved") instanceof Boolean value ? value : null;
        return new ThreadResolution(
                threadData(id, resolved, discussionNode, noteNodes),
                userLookup((Map<String, Object>) discussionNode.get("resolvedBy")),
                noteNodes.stream()
                        .filter(GitLabDiscussionSyncService::isComment)
                        .map(note -> new DiscussionComment(
                                note.get("id") instanceof String noteId ? noteId : null,
                                userLookup((Map<String, Object>) note.get("author"))))
                        .toList());
    }

    /**
     * Whether a discussion has comments and each one is stored nowhere: an erased person wrote it (#6206), or GitLab
     * deleted it after the read.
     */
    private boolean hasNoStoredComment(List<DiscussionComment> comments, Repository repository) {
        return !comments.isEmpty()
                && comments.stream()
                        .allMatch(comment -> (comment.author() != null
                                        && issueCommentProcessor.isErased(comment.author(), repository.getProviderId()))
                                || isDeleted(comment.globalId(), repository));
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

    /**
     * Processes a single discussion node, routing to diff thread/comment or general comment.
     *
     * @return int[3]: [diffNotes, generalNotes, skipped]
     */
    @SuppressWarnings("unchecked")
    private int[] processDiscussion(
            Map<String, Object> discussionNode,
            PullRequest pr,
            Repository repository,
            Long providerId,
            Long scopeId,
            long connectionId,
            @Nullable String head) {
        String discussionGlobalId = (String) discussionNode.get("id");
        if (discussionGlobalId == null) {
            return new int[] {0, 0, 1};
        }

        Boolean resolved = (Boolean) discussionNode.get("resolved");

        // Extract notes
        Map<String, Object> notesMap = (Map<String, Object>) discussionNode.get("notes");
        if (notesMap == null) {
            return new int[] {0, 0, 1};
        }

        List<Map<String, Object>> noteNodes = (List<Map<String, Object>>) notesMap.get("nodes");
        if (noteNodes == null || noteNodes.isEmpty()) {
            return new int[] {0, 0, 1};
        }

        // Detect notes truncation (100-note limit per discussion)
        Map<String, Object> notesPageInfo = (Map<String, Object>) notesMap.get("pageInfo");
        if (notesPageInfo != null && Boolean.TRUE.equals(notesPageInfo.get("hasNextPage"))) {
            log.warn(
                    "Discussion has more than 100 notes (truncated): discussionId={}, fetchedNotes={}",
                    discussionGlobalId,
                    noteNodes.size());
        }

        // Check if this is a diff discussion (any note has position)
        boolean isDiffDiscussion = noteNodes.stream().anyMatch(note -> note.get("position") != null);

        if (isDiffDiscussion) {
            return processDiffDiscussion(
                    discussionNode,
                    discussionGlobalId,
                    resolved,
                    noteNodes,
                    pr,
                    repository,
                    providerId,
                    scopeId,
                    connectionId,
                    head);
        } else {
            return processGeneralDiscussion(
                    discussionGlobalId, noteNodes, pr, repository, providerId, scopeId, connectionId, head);
        }
    }

    /**
     * Processes a diff discussion into PullRequestReviewThread + PullRequestReviewComment(s).
     */
    @SuppressWarnings("unchecked")
    private int[] processDiffDiscussion(
            Map<String, Object> discussionNode,
            String discussionGlobalId,
            @Nullable Boolean resolved,
            List<Map<String, Object>> noteNodes,
            PullRequest pr,
            Repository repository,
            Long providerId,
            Long scopeId,
            long connectionId,
            @Nullable String head) {
        int diffNotes = 0;
        int missed = 0;
        int withheld = 0;
        Map<String, Object> rootNote = findRootDiffNote(noteNodes);
        Map<String, Object> rootPosition = rootNote != null ? (Map<String, Object>) rootNote.get("position") : null;

        // Handled, not missed: an erased person's new note is stored nowhere, and a discussion with no other note gets
        // no thread. Their stored note keeps its place, so a reply to it stays a reply, as on the webhook; the writer
        // withholds its words. A note that GitLab deleted after this read is stored nowhere too. The thread's position
        // comes from the whole discussion.
        List<Map<String, Object>> storedNotes = noteNodes.stream()
                .filter(note -> !isComment(note) || !isDeleted(note.get("id"), repository))
                .filter(note -> !erasedAuthorsComment(note, providerId) || isStored(note, providerId))
                .toList();
        if (storedNotes.size() < noteNodes.size()
                && storedNotes.stream().noneMatch(GitLabDiscussionSyncService::isComment)) {
            return new int[] {0, 0, 0};
        }

        // The thread for the comments; its resolution is recorded from the whole read (applyThreadResolutions).
        var threadData = threadData(discussionGlobalId, resolved, discussionNode, noteNodes);
        PullRequestReviewThread thread = threadProcessor.findOrCreateThread(threadData, pr, providerId, scopeId);
        if (thread == null) {
            return new int[] {0, 0, 1};
        }

        // The thread starter creates a review; subsequent replies remain comments.
        Map<Long, PullRequestReview> reviewsByAuthor =
                reconcileDiscussionReview(storedNotes, discussionGlobalId, pr, repository, providerId, scopeId);

        // Process each note in the discussion as a review comment
        PullRequestReviewComment previousComment = null;
        for (Map<String, Object> noteNode : storedNotes) {
            // Skip system and internal notes within discussions
            if (Boolean.TRUE.equals(noteNode.get("system")) || Boolean.TRUE.equals(noteNode.get("internal"))) {
                continue;
            }

            String noteGlobalId = (String) noteNode.get("id");
            if (noteGlobalId == null) {
                missed++;
                continue;
            }

            // Extract position data for this note. Reply notes in GitLab can omit their
            // own position; fall back to the root diff note's position so path/line/sha
            // are still populated on every comment.
            Map<String, Object> position = (Map<String, Object>) noteNode.get("position");
            Map<String, Object> effectivePosition = position != null ? position : rootPosition;

            String noteFilePath = null;
            Integer noteNewLine = null;
            Integer noteOldLine = null;
            String newPath = null;
            String oldPath = null;
            String noteHeadSha = null;
            String noteBaseSha = null;
            String noteStartSha = null;

            if (effectivePosition != null) {
                noteFilePath = (String) effectivePosition.get("filePath");
                noteNewLine = GitLabFieldUtils.toInteger(effectivePosition.get("newLine"));
                noteOldLine = GitLabFieldUtils.toInteger(effectivePosition.get("oldLine"));
                newPath = (String) effectivePosition.get("newPath");
                oldPath = (String) effectivePosition.get("oldPath");

                Map<String, Object> diffRefs = (Map<String, Object>) effectivePosition.get("diffRefs");
                if (diffRefs != null) {
                    noteHeadSha = (String) diffRefs.get("headSha");
                    noteBaseSha = (String) diffRefs.get("baseSha");
                    noteStartSha = (String) diffRefs.get("startSha");
                }
            }

            @SuppressWarnings("unchecked")
            Long authorId = GitLabUserService.userId(userLookup((Map<String, Object>) noteNode.get("author")));
            User author = resolveAuthor(noteNode, providerId);

            var noteData = new GitLabPullRequestReviewCommentProcessor.DiffNoteData(
                    noteGlobalId,
                    (String) noteNode.get("body"),
                    (String) noteNode.get("url"),
                    noteFilePath,
                    noteNewLine,
                    noteOldLine,
                    newPath,
                    oldPath,
                    noteHeadSha,
                    noteBaseSha,
                    noteStartSha,
                    parseTimestamp((String) noteNode.get("createdAt")),
                    parseTimestamp((String) noteNode.get("updatedAt")));

            PullRequestReview review =
                    author != null && author.getNativeId() != null ? reviewsByAuthor.get(author.getNativeId()) : null;

            var commentContext = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                    thread,
                    pr,
                    author,
                    providerId,
                    previousComment, // first note has no parent, subsequent notes are replies
                    review,
                    scopeId,
                    true,
                    authorId);
            PullRequestReviewComment comment = reviewCommentProcessor.findOrCreateComment(
                    noteData, commentContext, commentRead(noteNode, head, connectionId));

            if (comment != null) {
                diffNotes++;
                previousComment = comment;
            } else if (issueCommentProcessor.erased(providerId, authorId)) {
                // A note that the writer withheld for an erased author is handled, never missing.
                withheld++;
            } else {
                missed++;
            }
        }
        // The writer withheld every note after the thread was created, as an erasure committed meanwhile.
        if (previousComment == null && missed == 0 && withheld > 0) threadProcessor.deleteIfEmpty(thread, pr);

        return new int[] {diffNotes, 0, missed};
    }

    /**
     * Only an original inline comment is a review; discussion replies stay comments. The original is the first note
     * that Hephaestus stores, as on the webhook, where it is the note with no earlier stored note in its thread. A
     * stored note of an erased person stays the original and names nobody, so a reply to it starts no review and earns
     * no review credit. A reply to their note that was never stored is the original on both paths.
     */
    private Map<Long, PullRequestReview> reconcileDiscussionReview(
            List<Map<String, Object>> noteNodes,
            String discussionGlobalId,
            PullRequest pr,
            Repository repository,
            Long providerId,
            Long scopeId) {
        var root = noteNodes.stream()
                .filter(note -> !Boolean.TRUE.equals(note.get("system")) && !Boolean.TRUE.equals(note.get("internal")))
                .findFirst()
                .orElse(null);
        if (root == null) {
            return Map.of();
        }
        User author = resolveAuthor(root, providerId);
        if (author == null || author.getNativeId() == null) return Map.of();
        ProcessingContext ctx = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITLAB);
        PullRequestReview review = reviewReconciler.findOrCreateCommentedReview(
                pr,
                author,
                // GraphQL gives the current position, which follows the diff, and not the commit of the note.
                new GitLabReviewReconciler.Discussion(
                        discussionGlobalId, parseTimestamp((String) root.get("createdAt")), null),
                providerId,
                ctx);
        return review == null ? Map.of() : Map.of(author.getNativeId(), review);
    }

    /**
     * Processes a general discussion into IssueComment(s) via the existing processor.
     */
    private int[] processGeneralDiscussion(
            String discussionGlobalId,
            List<Map<String, Object>> noteNodes,
            PullRequest pr,
            Repository repository,
            Long providerId,
            Long scopeId,
            long connectionId,
            @Nullable String head) {
        int generalNotes = 0;
        int missed = 0;

        for (Map<String, Object> noteNode : noteNodes) {
            if (Boolean.TRUE.equals(noteNode.get("internal"))) continue;
            // A system note is not a comment, but the ones that record a review decision are the only
            // place GitLab says who approved, withdrew an approval or requested changes, and when.
            if (Boolean.TRUE.equals(noteNode.get("system"))) {
                recordReviewDecisionFromSystemNote(noteNode, pr, providerId);
                continue;
            }

            String globalId = (String) noteNode.get("id");
            if (globalId == null) {
                missed++;
                continue;
            }

            try {
                long noteId = GitLabSyncConstants.extractNumericId(globalId);
                @SuppressWarnings("unchecked")
                Map<String, Object> authorMap = (Map<String, Object>) noteNode.get("author");

                var syncData = new GitLabIssueCommentProcessor.SyncNoteData(
                        noteId,
                        (String) noteNode.get("body"),
                        (String) noteNode.get("url"),
                        authorMap != null ? (String) authorMap.get("id") : null,
                        authorMap != null ? (String) authorMap.get("username") : null,
                        authorMap != null ? (String) authorMap.get("name") : null,
                        authorMap != null ? (String) authorMap.get("avatarUrl") : null,
                        authorMap != null ? (String) authorMap.get("webUrl") : null,
                        GitLabUserLookup.botOf(authorMap),
                        noteNode.get("createdAt") != null
                                ? noteNode.get("createdAt").toString()
                                : null,
                        noteNode.get("updatedAt") != null
                                ? noteNode.get("updatedAt").toString()
                                : null);

                if (issueCommentProcessor.processFromSync(
                                syncData,
                                pr,
                                providerId,
                                scopeId,
                                discussionGlobalId,
                                commentRead(noteNode, head, connectionId))
                        != null) {
                    generalNotes++;
                } else if (!issueCommentProcessor.isErasedAuthor(syncData, providerId)
                        && !isDeleted(globalId, repository)) {
                    // A note that the writer withheld for an erased author or a deletion is handled, never missing.
                    missed++;
                }
            } catch (SyncRunLostException | ConcurrencyFailureException conflict) {
                // Swallowed, it leaves the enclosing write rollback-only and its commit fails untyped.
                throw conflict;
            } catch (Exception e) {
                log.warn("Error processing general note: error={}", e.getClass().getSimpleName());
                missed++;
            }
        }

        return new int[] {0, generalNotes, missed};
    }

    void recordReviewDecisionFromSystemNote(Map<String, Object> noteNode, PullRequest pr, Long providerId) {
        String body = String.valueOf(noteNode.get("body"));
        String noteGlobalId = (String) noteNode.get("id");
        Instant at = parseTimestamp((String) noteNode.get("createdAt"));
        if (noteGlobalId == null || at == null || !GitLabReviewReconciler.isReviewDecision(body)) {
            return;
        }
        User author = resolveAuthor(noteNode, providerId);
        if (author == null) {
            return;
        }
        reviewReconciler.recordSystemNote(
                pr, author, new GitLabReviewReconciler.SystemNote(body, at, noteGlobalId, false), pr.getProviderId());
    }

    private static boolean isComment(Map<String, Object> note) {
        return !Boolean.TRUE.equals(note.get("system")) && !Boolean.TRUE.equals(note.get("internal"));
    }

    /** The answer holds until this write ends, so the writer below stores no note that GitLab deleted. */
    private boolean isDeleted(@Nullable Object noteGlobalId, Repository repository) {
        try {
            return noteGlobalId instanceof String globalId
                    && issueCommentProcessor.isDeleted(
                            repository.getId(), GitLabSyncConstants.extractNumericId(globalId));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean isStored(Map<String, Object> note, Long providerId) {
        return note.get("id") instanceof String globalId && reviewCommentProcessor.isStored(globalId, providerId);
    }

    @SuppressWarnings("unchecked")
    private boolean erasedAuthorsComment(Map<String, Object> note, Long providerId) {
        return isComment(note)
                && issueCommentProcessor.skipsNoteOfErasedAuthor(
                        userLookup((Map<String, Object>) note.get("author")), providerId);
    }

    /**
     * Returns the first note in the discussion that carries a non-null {@code position}.
     * Used to source thread-level metadata (path, line, side, SHAs) when the leading
     * note is a reply without its own position.
     */
    @Nullable
    private static Map<String, Object> findRootDiffNote(List<Map<String, Object>> noteNodes) {
        for (Map<String, Object> note : noteNodes) {
            if (note.get("position") != null) {
                return note;
            }
        }
        return null;
    }

    /** The note's author, or nobody when GitLab names an erased person, whom a sync links to nothing (#6188). */
    @SuppressWarnings("unchecked")
    @Nullable
    private User resolveAuthor(Map<String, Object> noteNode, Long providerId) {
        GitLabUserLookup author = userLookup((Map<String, Object>) noteNode.get("author"));
        return author == null || issueCommentProcessor.isErased(author, providerId)
                ? null
                : issueCommentProcessor.findOrCreateAuthor(author, providerId);
    }

    private static @Nullable GitLabUserLookup userLookup(@Nullable Map<String, Object> user) {
        if (user == null) {
            return null;
        }
        return GitLabUserLookup.of(
                (String) user.get("id"),
                (String) user.get("username"),
                (String) user.get("name"),
                (String) user.get("avatarUrl"),
                (String) user.get("webUrl"),
                GitLabUserLookup.botOf(user));
    }

    @Nullable
    static Instant parseTimestamp(@Nullable String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            // The GitLab server writes this value with no length bound. A cut copy could split a credential so
            // that the log mask misses it, so the record gives the length only.
            log.warn("Could not parse discussion timestamp: length={}", value.length());
            return null;
        }
    }
}
