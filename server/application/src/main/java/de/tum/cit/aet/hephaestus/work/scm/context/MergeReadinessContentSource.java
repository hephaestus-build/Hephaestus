package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.Reach;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.AskedReviewer;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Change;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangeContent;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangedFile;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ClosingIssue;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.CodeThread;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Review;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ThreadComment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;
import java.util.function.LongConsumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Materialises {@code inputs/context/merge_readiness.json}: for the developer's open authored pull requests, what
 * the provider says about merging and what participants wrote, the work's author included. Each comment carries its
 * author's relation to the work, from stored identities; a comment is never a review, and only a recorded review
 * approves or requests changes. An approval with an empty body is not the whole review — a condition often sits in a
 * general note or an inline thread beside it, and resolving that thread does not show the condition was met. Its description and the issues the provider records it closing, with their bodies,
 * carry conditions too: a closing link says the provider will close the issue on merge, not that the issue's
 * conditions are met, and a stored list can miss a link whose read failed. One that is only listed in
 * {@code notLoaded} is read on demand from the {@code resource} its entry carries, as is the developer's closed or
 * merged work from its entry in {@code recent_authored_work.json}: the list is for work still to merge, the detail for
 * any work they authored, with its stored state saying which.
 *
 * <p>Each read is one snapshot: the pages of a scan are ordered by thread state a sync may change between them, so
 * under read-committed a row could slip past the offset unread.
 *
 * <p>It is the stored copy, not a live read: GitHub and GitLab sync incrementally and webhooks update single
 * fields, so no stored timestamp proves merge state, checks or approvals are current. A discussion list is
 * {@code COMPLETE} only after a whole provider read and when its local caps permit it. A whole read does not
 * establish current provider state.
 * Not cached, so every stored note, approval and pipeline change reaches the next turn without an eviction per
 * event.
 */
@Component
@RequiredArgsConstructor
public class MergeReadinessContentSource implements ContentSource {

    public static final String OUTPUT_KEY = ConversationContextPaths.MERGE_READINESS;

    /** One item path, which a {@code read} of the turn's context folder stages on demand. */
    private static final Pattern ITEM_KEY = Pattern.compile("inputs/context/merge_readiness/([1-9][0-9]{0,18})\\.json");

    private static final int MAX_DETAILED = 5;
    private static final int MAX_LISTED = 20;
    private static final int MAX_NOTES = 10;
    private static final int MAX_REVIEWS_READ = 30;
    private static final int MAX_REVIEWERS = 5;
    private static final int MAX_THREADS = 5;
    private static final int MAX_THREAD_COMMENTS = 3;
    private static final int MAX_CLOSING_ISSUES = 5;
    private static final int MAX_COMMITS = 20;
    private static final int MAX_FILES = 50;
    private static final int MAX_FILE_CHANGES_READ = 500;
    private static final int MAX_HUNK_CHARS = 1_500;

    /** What a closing issue is to the pull request: the provider records it as closed by a merge, nothing more. */
    private static final String CLOSING_RELATION = "PROVIDER_RECORDED_CLOSING_CANDIDATE";

    /** Stored comments read per channel per pull request, however many are Hephaestus's own. */
    private static final int SCAN_BUDGET = 200;

    private static final int SCAN_PAGE = 50;

    private static final String DISMISSED = PullRequestReview.State.DISMISSED.name();

    private final ScmConversationWorkQuery work;
    private final OwnWork own;
    private final ObjectMapper objectMapper;
    private final IntegrationManifestRegistry manifests;
    private final DeliveredPullRequestCommentLookup deliveredComments;

    @Override
    public boolean supports(ConversationContextRequest request) {
        return true;
    }

    @Override
    public boolean required() {
        return false;
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
        ObjectNode payload = buildPayload(request.workspaceId(), request.developerId());
        nameItems(request.sources(), payload, OUTPUT_KEY);
        try {
            files.put(OUTPUT_KEY, objectMapper.writeValueAsBytes(payload));
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize merge readiness context", e);
        }
    }

    /** The on-demand key of one pull request's detail, published as the {@code resource} of its entries. */
    public static String resourceOf(long pullRequestId) {
        return ConversationContextPaths.mergeReadiness(pullRequestId);
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Optional<JsonNode> read(
            long workspaceId, long accountId, String path, ConversationContextRequest.Sources sources) {
        return pullRequestIdOf(path).map(id -> {
            ObjectNode document =
                    inspectPayload(workspaceId, accountId, id, repository -> sources.repository(repository, path));
            nameItems(sources, document, path);
            return document;
        });
    }

    /** The pull requests, with the words of everyone who has a role on them, and the issues that they close. */
    private static void nameItems(ConversationContextRequest.Sources sources, JsonNode document, String file) {
        ScmContextJson.nameItems(sources, document, "pullRequestId", file);
        ScmContextJson.nameItems(sources, document, "issueId", file);
    }

    public static Optional<Long> pullRequestIdOf(String key) {
        Matcher matcher = ITEM_KEY.matcher(key);
        if (!matcher.matches()) return Optional.empty();
        try {
            return Optional.of(Long.parseLong(matcher.group(1)));
        } catch (NumberFormatException invalid) {
            return Optional.empty();
        }
    }

    /**
     * One pull request the developer authored, open, closed or merged, in the shape of the list and its scope apart
     * from state; {@code NOT_FOUND} otherwise.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public ObjectNode inspect(long workspaceId, long developerId, long pullRequestId) {
        return inspectPayload(workspaceId, developerId, pullRequestId, repository -> {});
    }

    /**
     * The document, telling {@code repositories} the pull request's repository. Its closing issues are of the same
     * repository ({@link ToolOwnWork#closingIssues}), so they add none.
     */
    private ObjectNode inspectPayload(
            long workspaceId, long developerId, long pullRequestId, LongConsumer repositories) {
        return build(workspaceId, developerId, (root, actors) -> {
            var matches = actors.stream()
                    .flatMap(reader -> own.of(reader).change(workspaceId, reader, pullRequestId).stream()
                            .map(pull -> new Match(reader, pull)))
                    .toList();
            if (matches.size() != 1) {
                root.put("status", "NOT_FOUND");
                root.put(
                        "reason",
                        "No pull request by this developer has that pullRequestId in this workspace. Copy the resource "
                                + "of an entry in recent_authored_work.json or merge_readiness.json.");
                return;
            }
            var match = matches.getFirst();
            Long repository = match.pull().work().repositoryId();
            if (repository != null) repositories.accept(repository);
            root.putArray("pullRequests").add(describe(workspaceId, match.reader(), match.pull(), true));
            root.putArray("notLoaded");
        });
    }

    private record Match(Reader reader, Change pull) {}

    ObjectNode buildPayload(Long workspaceId, Long developerId) {
        return build(workspaceId, developerId, (root, actors) -> {
            int limit = MAX_DETAILED + MAX_LISTED;
            var open = own.recent(
                    actors,
                    limit + 1,
                    (tool, reader) -> tool.openChanges(workspaceId, reader, limit + 1).stream()
                            .map(pull -> new Match(reader, pull))
                            .toList(),
                    match -> match.pull().work().updatedAt());
            ArrayNode detailed = root.putArray("pullRequests");
            ArrayNode notLoaded = root.putArray("notLoaded");
            for (int i = 0; i < Math.min(open.size(), MAX_DETAILED + MAX_LISTED); i++) {
                if (i < MAX_DETAILED) {
                    detailed.add(describe(
                            workspaceId, open.get(i).reader(), open.get(i).pull(), false));
                } else {
                    notLoaded.add(indexEntry(open.get(i).pull().work()));
                }
            }
            root.put("notLoadedTruncated", open.size() > MAX_DETAILED + MAX_LISTED);
        });
    }

    private ObjectNode build(Long workspaceId, Long developerId, BiConsumer<ObjectNode, List<Reader>> fill) {
        ObjectNode root = objectMapper.createObjectNode();
        // When this was read from the stored copy; nothing stored proves the provider has not changed since.
        root.put("readAt", Instant.now().toString());
        root.put("providerFreshness", "UNKNOWN");
        // An account without a linked actor on the connected instance has unknown pull requests, not none.
        var actors = work.actors(workspaceId, developerId);
        Reach reach = ScmConversationWorkQuery.reachOf(actors);
        if (reach != Reach.READABLE) {
            root.put("status", "UNAVAILABLE");
            root.put("reason", reach.unknownReason());
            return root;
        }
        fill.accept(
                root,
                actors.stream().filter(scope -> !scope.userIds().isEmpty()).toList());
        return fitted(root);
    }

    /**
     * Moves detail into {@code notLoaded}, newest last, until the JSON fits; the listing itself goes last. What
     * remains is always whole JSON that says what it left out.
     */
    private ObjectNode fitted(ObjectNode root) {
        if (!(root.get("pullRequests") instanceof ArrayNode detailed)
                || !(root.get("notLoaded") instanceof ArrayNode notLoaded)) {
            return root;
        }
        while (objectMapper.writeValueAsString(root).length() > ConversationContextPaths.MAX_CHARS) {
            if (!detailed.isEmpty()) {
                JsonNode dropped = detailed.remove(detailed.size() - 1);
                notLoaded.insert(0, indexEntry(dropped));
            } else if (!notLoaded.isEmpty()) {
                notLoaded.removeAll();
                root.put("notLoadedTruncated", true);
            } else {
                break;
            }
            root.put("sizeLimited", true);
        }
        return root;
    }

    private ObjectNode indexEntry(Work pr) {
        return objectMapper
                .createObjectNode()
                .put("pullRequestId", pr.id())
                .put("resource", resourceOf(pr.id()))
                .put("number", pr.number())
                .put("title", pr.title())
                .put("url", pr.url());
    }

    private ObjectNode indexEntry(JsonNode detail) {
        return objectMapper
                .createObjectNode()
                .put("pullRequestId", detail.path("pullRequestId").asLong())
                .put("resource", resourceOf(detail.path("pullRequestId").asLong()))
                .put("number", detail.path("number").asInt())
                .put("title", detail.path("title").asString())
                .put("url", detail.path("url").asString(null));
    }

    /**
     * @param change whether to add what changed — reviewers asked, labels, refs, commits and files — as one detail
     *     does
     */
    private ObjectNode describe(long workspaceId, Reader reader, Change pr, boolean change) {
        ToolOwnWork tool = own.of(reader);
        Work work = pr.work();
        var kind = Objects.requireNonNull(reader.kind());
        // Only a whole provider read can establish what is absent from a discussion.
        boolean notReadWhole = !pr.discussionWhole();
        ObjectNode node = objectMapper.createObjectNode();
        node.put("pullRequestId", work.id());
        node.put("resource", resourceOf(work.id()));
        node.put("number", work.number());
        node.put("title", work.title());
        node.put("url", work.url());
        node.put("state", work.state());
        node.put("isDraft", work.draft());
        if (pr.merged() != null) {
            node.put("isMerged", pr.merged());
        }
        RecentAuthoredWorkContentSource.putInstant(node, "mergedAt", work.mergedAt());
        Person merger = pr.mergedBy();
        if (merger != null) {
            node.put("mergedBy", merger.login());
            if (merger.bot()) {
                node.put("mergedByBot", true);
            }
        }
        if (pr.body() != null && !pr.body().isBlank()) {
            ScmContextJson.putText(node, "description", pr.body());
        }
        // Webhooks advance it without re-reading merge state, so the fields below can be older.
        node.put("recordUpdatedAt", textOrUnknown(pr.writtenAt()));
        Boolean mergeable = pr.mergeable();
        node.put("mergeable", mergeable == null ? "UNKNOWN" : mergeable ? "YES" : "NO");
        node.put("mergeStateStatus", textOrUnknown(pr.mergeState()));
        node.put("reviewDecision", approval(pr.reviewDecision()));
        node.put("headSha", pr.headSha());
        node.put("checks", textOrUnknown(pr.checks()));
        node.put("checksFor", checksFor(pr));
        node.put("checksSha", pr.checksSha());
        node.put("checksObserved", checksObserved(pr));
        node.put("checksObservedAt", textOrUnknown(pr.checksObservedAt()));
        if (change) {
            putChange(node, pr, tool.content(workspaceId, reader, work.id(), MAX_COMMITS, MAX_FILE_CHANGES_READ));
        }

        List<Review> recent = tool.latestReviews(reader, work.id(), MAX_REVIEWS_READ);
        ArrayNode reviews = node.putArray("latestReviews");
        Set<Person> seen = new HashSet<>();
        boolean reviewsCut = recent.size() == MAX_REVIEWS_READ;
        for (Review review : recent) {
            Person reviewer = review.reviewer();
            if (reviewer == null || !seen.add(reviewer)) {
                continue;
            }
            if (reviews.size() == MAX_REVIEWERS) {
                reviewsCut = true;
                break;
            }
            ObjectNode entry = reviews.addObject();
            entry.put("reviewer", reviewer.login());
            if (reviewer.bot()) {
                entry.put("bot", true);
            }
            // GitHub keeps a dismissed review's original state beside the flag; a dismissed approval approves nothing.
            if (review.dismissed() && !DISMISSED.equals(review.state())) {
                entry.put("state", DISMISSED);
                entry.put("dismissedState", review.state());
            } else {
                entry.put("state", review.state());
            }
            RecentAuthoredWorkContentSource.putInstant(entry, "submittedAt", review.submittedAt());
            entry.put("url", review.url());
            entry.put("commit", review.commit());
            entry.put(
                    "commitFor",
                    ScmManifest.find(manifests, kind)
                            .map(manifest -> manifest.reviewCommitFor(review.commit(), pr.headSha()))
                            .orElse("UNKNOWN"));
            if (review.body() != null && !review.body().isBlank()) {
                reviewsCut |= ScmContextJson.putBody(entry, review.body());
            }
        }
        node.put("latestReviewsStatus", reviewsCut || notReadWhole ? "TRUNCATED" : "COMPLETE");

        var posted = deliveredComments.findForPullRequest(workspaceId, work.id(), ScmItemEvents.PULL_REQUEST);
        List<Comment> notes = new ArrayList<>();
        boolean notesUnread = scan(page -> tool.comments(work.id(), page, SCAN_PAGE), note -> {
            // An erased comment keeps its row and no body.
            if (!posted.general().contains(note.nativeId())
                    && note.body() != null
                    && !note.body().isBlank()) {
                notes.add(note);
            }
            return notes.size() <= MAX_NOTES;
        });
        boolean notesCut = notesUnread || notes.size() > MAX_NOTES;
        ArrayNode noteArray = node.putArray("generalNotes");
        // Newest first from the tool; listed oldest first.
        for (Comment note : notes.subList(0, Math.min(notes.size(), MAX_NOTES)).reversed()) {
            notesCut |= ScmContextJson.putComment(noteArray, work.author(), note, Objects.requireNonNull(note.body()));
        }
        node.put("generalNotesStatus", notesCut || notReadWhole ? "TRUNCATED" : "COMPLETE");

        // A thread's rows arrive together; one holding only Hephaestus's own comments is never kept.
        Map<CodeThread, List<ThreadComment>> others = new LinkedHashMap<>();
        Set<CodeThread> repliedTo = new HashSet<>();
        boolean threadsUnread = scan(page -> tool.threadComments(reader, work.id(), page, SCAN_PAGE), row -> {
            CodeThread thread = row.thread();
            long nativeId = row.comment().nativeId();
            if (posted.inline().contains(nativeId)) {
                if (posted.inlineFeedback().contains(nativeId)) repliedTo.add(thread);
                return true;
            }
            if (!others.containsKey(thread) && others.size() == MAX_THREADS) {
                others.put(thread, List.of());
                return false;
            }
            // The thread of an erased comment stays: while it is open, it still waits for a resolution.
            var kept = others.computeIfAbsent(thread, t -> new ArrayList<>());
            if (row.comment().body() != null) {
                kept.add(row);
            }
            return true;
        });
        boolean threadsCut = threadsUnread || others.size() > MAX_THREADS;
        ArrayNode threads = node.putArray("threads");
        for (Map.Entry<CodeThread, List<ThreadComment>> kept :
                others.entrySet().stream().limit(MAX_THREADS).toList()) {
            CodeThread thread = kept.getKey();
            List<ThreadComment> comments = kept.getValue();
            ObjectNode entry = threads.addObject();
            entry.put("state", thread.state());
            if (thread.resolvedBy() != null) {
                entry.put("resolvedBy", thread.resolvedBy());
            }
            entry.put("path", thread.path());
            entry.put("line", thread.line());
            entry.put("outdated", thread.outdated());
            if (repliedTo.contains(thread)) {
                entry.put("repliesToHephaestusNote", true);
            }
            String hunk = comments.isEmpty() ? null : comments.getFirst().diffHunk();
            if (change && hunk != null && !hunk.isBlank()) {
                // The lines the thread's first comment was written on, as the provider stored them.
                ScmContextJson.putText(entry, "diffHunk", hunk, MAX_HUNK_CHARS);
            }
            threadsCut |= comments.size() > MAX_THREAD_COMMENTS;
            ArrayNode shown = entry.putArray("comments");
            for (ThreadComment row : comments.subList(0, Math.min(comments.size(), MAX_THREAD_COMMENTS))) {
                threadsCut |= ScmContextJson.putComment(
                        shown,
                        work.author(),
                        row.comment(),
                        Objects.requireNonNull(row.comment().body()));
            }
        }
        node.put("threadsStatus", threadsCut || notReadWhole ? "TRUNCATED" : "COMPLETE");

        List<ClosingIssue> closing = tool.closingIssues(workspaceId, reader, work.id(), MAX_CLOSING_ISSUES + 1);
        boolean closingCut = closing.size() > MAX_CLOSING_ISSUES;
        ArrayNode closes = node.putArray("closingIssues");
        for (ClosingIssue closed : closing.subList(0, Math.min(closing.size(), MAX_CLOSING_ISSUES))) {
            Work issue = closed.work();
            ObjectNode entry = closes.addObject();
            entry.put("issueId", issue.id());
            entry.put("number", issue.number());
            entry.put("title", issue.title());
            entry.put("url", issue.url());
            entry.put("state", issue.state());
            entry.put("relation", CLOSING_RELATION);
            if (closed.body() != null && !closed.body().isBlank()) {
                closingCut |= ScmContextJson.putBody(entry, closed.body());
            }
        }
        // Every closing issue is in the pull request's repository, so one question covers those that were left out.
        boolean confirmed = work.repositoryId() != null
                && reader.repositories(Feature.ISSUES).contains(work.repositoryId());
        node.put("closingIssuesStatus", !confirmed ? "UNKNOWN" : closingCut ? "TRUNCATED" : "COMPLETE");
        return node;
    }

    /**
     * What one pull request changes and who it waits for, from the stored copy: requested reviewers and whether each
     * still owes a verdict, requested teams, labels, refs, the commits the provider associates with it, and the files
     * those commits touched. File changes exist only for commits whose details were captured, so {@code filesCoverage}
     * says whether the list can be whole; an absent file is never inferred. Sums per file over the commits, not the
     * provider's diff, and no code.
     */
    private void putChange(ObjectNode node, Change pr, ChangeContent content) {
        RecentAuthoredWorkContentSource.putRepository(node, pr.work());
        node.put("baseRef", pr.baseRef());
        node.put("headRef", pr.headRef());
        RecentAuthoredWorkContentSource.putDates(node, pr.work());
        RecentAuthoredWorkContentSource.putStrings(node, "labels", content.labels());
        ArrayNode reviewers = node.putArray("requestedReviewers");
        for (AskedReviewer reviewer : content.reviewers()) {
            ObjectNode entry = reviewers.addObject();
            entry.put("login", reviewer.login());
            entry.put("awaitingVerdict", reviewer.awaited());
            if (reviewer.state() != null) {
                entry.put("reviewState", reviewer.state());
            }
        }
        RecentAuthoredWorkContentSource.putStrings(node, "requestedTeams", content.teams());
        node.put("reviewersObservedAt", textOrUnknown(content.reviewersObservedAt()));

        Integer commitsOnProvider = pr.commits();
        if (commitsOnProvider != null) {
            node.put("commitsOnProvider", commitsOnProvider);
            node.put("changedFilesOnProvider", pr.changedFiles());
        }
        ArrayNode commitArray = node.putArray("commits");
        content.commits().stream()
                .limit(MAX_COMMITS)
                .forEach(commit -> ScmContextJson.putCommit(commitArray.addObject(), commit));
        node.put("commitsTruncated", content.commits().size() > MAX_COMMITS);

        Map<String, ObjectNode> files = new LinkedHashMap<>();
        List<ChangedFile> changes = content.files();
        boolean filesCut = changes.size() > MAX_FILE_CHANGES_READ;
        for (ChangedFile fileChange : changes.subList(0, Math.min(changes.size(), MAX_FILE_CHANGES_READ))) {
            ObjectNode file = files.computeIfAbsent(
                    fileChange.path(),
                    path -> objectMapper
                            .createObjectNode()
                            .put("path", path)
                            .put("additions", 0)
                            .put("deletions", 0));
            file.put("changeType", fileChange.changeType());
            file.put("additions", file.path("additions").asInt() + fileChange.additions());
            file.put("deletions", file.path("deletions").asInt() + fileChange.deletions());
        }
        ArrayNode fileArray = node.putArray("files");
        files.values().stream().limit(MAX_FILES).forEach(fileArray::add);
        filesCut |= files.size() > MAX_FILES;
        node.put(
                "filesCoverage",
                content.capturedCommits() == 0
                        ? "NOT_CAPTURED"
                        : content.capturedCommits() == content.storedCommits()
                                        && commitsOnProvider != null
                                        && content.storedCommits() >= commitsOnProvider
                                        && !filesCut
                                ? "COMPLETE"
                                : "PARTIAL");
    }

    /**
     * Reads stored comments a page at a time until {@code visitor} returns false or the scan reaches
     * {@link #SCAN_BUDGET} rows.
     *
     * @return whether the budget ran out with rows possibly unread — the caller then cannot claim a complete list
     */
    private static <T> boolean scan(IntFunction<List<T>> page, Predicate<T> visitor) {
        for (int read = 0; read < SCAN_BUDGET; read += SCAN_PAGE) {
            List<T> rows = page.apply(read / SCAN_PAGE);
            for (T row : rows) {
                if (!visitor.test(row)) {
                    return false;
                }
            }
            if (rows.size() < SCAN_PAGE) {
                return false;
            }
        }
        return true;
    }

    /** Whether the recorded check state belongs to the commit the pull request now points at. */
    private static String checksFor(Change pr) {
        return commitFor(pr.checksSha(), pr.headSha());
    }

    /** Whether {@code commit} is the head the pull request now points at; unknown where either is not recorded. */
    private static String commitFor(@Nullable String commit, @Nullable String head) {
        if (commit == null || head == null) {
            return "UNKNOWN";
        }
        return commit.equals(head) ? "CURRENT_HEAD" : "OTHER_COMMIT";
    }

    // Missing or skipped GitLab pipelines establish no failure or CI configuration.
    // Check results from another head cannot describe the reviewed head.
    private static String checksObserved(Change pr) {
        if (pr.checks() == null || !"CURRENT_HEAD".equals(checksFor(pr))) {
            return "NOT_CAPTURED";
        }
        return switch (CheckState.valueOf(pr.checks())) {
            case NO_PIPELINE -> "NO_PIPELINE_REPORTED";
            case SKIPPED -> "SKIPPED_PIPELINE_REPORTED";
            case NONE -> "NONE_REPORTED";
            case SUCCESS, FAILURE, PENDING, CANCELLED -> "STATUS_REPORTED";
        };
    }

    /**
     * The provider's approval state in the words a developer reads: a conversation answer repeats this field to them.
     * {@code REVIEW_REQUIRED} says only that the approvals do not meet the requirement, not how many people approved.
     */
    private static String approval(@Nullable String decision) {
        if (decision == null) {
            return "UNKNOWN";
        }
        return switch (ReviewDecision.valueOf(decision)) {
            case APPROVED -> "approved";
            case CHANGES_REQUESTED -> "changes requested";
            case REVIEW_REQUIRED -> "not approved yet";
        };
    }

    private static String textOrUnknown(@Nullable Object value) {
        return value == null ? "UNKNOWN" : value.toString();
    }
}
