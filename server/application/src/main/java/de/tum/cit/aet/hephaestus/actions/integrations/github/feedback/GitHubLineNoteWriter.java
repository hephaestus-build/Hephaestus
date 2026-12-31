package de.tum.cit.aet.hephaestus.actions.integrations.github.feedback;

import static de.tum.cit.aet.hephaestus.actions.integrations.github.feedback.GitHubPrNodeIdResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.actions.integrations.github.feedback.GitHubSummaryWriter.PrCoordinates;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.CommentText;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.ScmCommentFormatter.Footer;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.actions.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.actions.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.actions.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.actions.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.actions.spi.CopyForm;
import de.tum.cit.aet.hephaestus.actions.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.actions.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.actions.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.actions.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.actions.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.actions.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.actions.spi.InlineComment;
import de.tum.cit.aet.hephaestus.actions.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.actions.spi.LiveHead;
import de.tum.cit.aet.hephaestus.actions.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.event.Level;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;

/**
 * Stages a package as one pending review with its threads, then submits it once, the only notifying write. A stop
 * before the submission deletes the pending review, so a private draft never outlives the send that staged it.
 * A lost response permits readback only. Verify copies at {@link CommentTarget#version}; resolved or
 * outdated threads still count.
 */
@Component
@ConditionalOnServerRole
@OutboundEgressGateway
public class GitHubLineNoteWriter implements InlineCommentWriter {

    private static final int THREADS_PAGE_SIZE = 100;

    private static final int MAX_THREAD_PAGES = 20;

    /** To create the review, read it back with its threads, submit it, and read both again. */
    private static final int CALLS_BESIDE_THE_NOTES = 6;

    private final GitHubCalls gitHub;

    private final GitHubPrNodeIdResolver prNodeIdResolver;
    private final OutboundEgressGuard egressGuard;
    private final ScmCommentTargetResolver targets;
    private final ScmCommentFormatter formatter;
    private final GitHubOwnComments own;

    public GitHubLineNoteWriter(
            GitHubCalls gitHub,
            GitHubPrNodeIdResolver prNodeIdResolver,
            OutboundEgressGuard egressGuard,
            ScmCommentTargetResolver targets,
            ScmCommentFormatter formatter) {
        this.gitHub = gitHub;
        this.prNodeIdResolver = prNodeIdResolver;
        this.egressGuard = egressGuard;
        this.targets = targets;
        this.formatter = formatter;
        this.own = new GitHubOwnComments(gitHub, prNodeIdResolver);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public LiveHead liveHead(CommentTarget target) {
        try {
            String reviewed = commitOid(target);
            if (reviewed == null) return LiveHead.READ_FAILED;
            var pr = GitHubSummaryWriter.parseSubjectExternalId(targets.subject(target, kind()));
            String head = execute(
                            gitHub.ofWorkspace(
                                    target.item().workspaceId(),
                                    target.integration().connectionId()),
                            "GetFeedbackPullRequestHead",
                            Map.of("owner", pr.owner(), "name", pr.name(), "number", pr.number()))
                    .field("repository.pullRequest.headRefOid")
                    .getValue();
            if (head == null || head.isBlank()) return LiveHead.READ_FAILED;
            return head.equalsIgnoreCase(reviewed) ? LiveHead.CURRENT : LiveHead.MOVED;
        } catch (RuntimeException unknown) {
            return ProviderReply.causeOf(unknown, ProviderReply.ThrottleException.class) == null
                    ? LiveHead.READ_FAILED
                    : LiveHead.RATE_LIMITED;
        }
    }

    @Override
    public CopyWriteResult postPackage(CommentTarget target, CommentBatch publication, CopyWriteFence fence) {
        if (publication.copyIds().isEmpty()) return CopyWriteResult.of(List.of());
        long workspace = target.item().workspaceId();
        GitHubCalls.Access work = null;
        boolean fenced = false;
        boolean submitting = false;
        String staged = null;
        try {
            String commit = commitOid(target);
            if (commit == null)
                return InlineCommentWriter.notSent(
                        this, target, publication, CopyNotSentReason.REVIEWED_VERSION_UNREADABLE, Level.WARN);
            var footer = formatter.footer(target.item());
            var pr = GitHubSummaryWriter.parseSubjectExternalId(targets.subject(target, kind()));
            work = gitHub.ofWorkspace(workspace, target.integration().connectionId());
            var copies = indexCopies(work, pr, publication.notes(), commit);
            String body = publication.summary() == null
                    ? packageMarker(publication)
                    : GitHubSummaryWriter.reviewBody(targets, target, pr, footer.summary(publication.summary()));
            var reviews = reviewLookup(work, pr, packageMarker(publication), commit, noteMarkers(publication));
            if (reviews.conflict())
                return InlineCommentWriter.notSent(
                        this, target, publication, CopyNotSentReason.REVIEW_CONFLICT, Level.WARN);
            if (reviews.submitted() != null) {
                // A receipt is recorded only on a fenced copy.
                if (!fence.beforeCreate(publication.copyIds(), List.of()))
                    return InlineCommentWriter.notSent(
                            this, target, publication, CopyNotSentReason.FENCE_REFUSED, Level.INFO);
                return CopyWriteResult.of(receipts(publication, reviews.submitted(), copies));
            }
            if (publication.notes().stream().anyMatch(note -> copies.containsKey(note.writeKey()))
                    && reviews.pending() == null)
                return InlineCommentWriter.notSent(
                        this, target, publication, CopyNotSentReason.PENDING_REVIEW_MISSING, Level.WARN);
            String pending = reviews.pending();
            // Before the fence, so that a limit at the read of the pull request lets the feedback wait.
            Map<String, Object> newReview = pending != null
                    ? Map.of()
                    : Map.of(
                            "pullRequestId",
                            prNodeIdResolver.resolve(work, pr.owner(), pr.name(), pr.number()),
                            "body",
                            body,
                            "commitOID",
                            commit,
                            "threads",
                            List.of());
            // The reads above can have spent the calls that the package needs. After the write start it cannot wait.
            int calls = publication.notes().size() + CALLS_BESIDE_THE_NOTES;
            if (gitHub.limitOf(workspace, target.integration().connectionId())
                    .map(RateLimitSnapshot::remaining)
                    .filter(left -> left < calls)
                    .isPresent())
                return InlineCommentWriter.notSent(
                        this, target, publication, CopyNotSentReason.RATE_LIMITED, Level.INFO);
            egressGuard.requireDeliveryAllowed("github.publish-feedback-package");
            // A refused fence started nothing: the copies stay as they were.
            if (!fence.beforeCreate(publication.copyIds(), List.of()))
                return InlineCommentWriter.notSent(
                        this, target, publication, CopyNotSentReason.FENCE_REFUSED, Level.INFO);
            fenced = true;
            staged = pending;
            if (pending == null) {
                var response = execute(work, "AddPullRequestReviewWithThreads", newReview);
                pending = response.field("addPullRequestReview.pullRequestReview.id")
                        .getValue();
                staged = pending;
                if (pending == null
                        || !"PENDING"
                                .equals(response.field("addPullRequestReview.pullRequestReview.state")
                                        .getValue())) return publication.attempted();
            }
            for (var note : publication.notes()) {
                var copy = copies.get(note.writeKey());
                if (copy != null) {
                    if (!copy.verified()) return publication.attempted();
                    continue;
                }
                if (!fence.beforeCreate(List.of(), List.of()))
                    return discarded(work, target, pending, publication, Level.INFO);
                var input = buildThread(note.anchor(), postedBody(footer, note));
                input.put("pullRequestReviewId", pending);
                var created = execute(work, "AddFeedbackReviewThread", Map.of("input", input));
                String id =
                        created.field("addPullRequestReviewThread.thread.id").getValue();
                if (id == null) return discarded(work, target, pending, publication, Level.WARN);
            }
            // Re-read the entire pending review before the single notifying write. Never submit a foreign draft.
            var beforeSubmit = reviewLookup(work, pr, packageMarker(publication), commit, noteMarkers(publication));
            var complete = indexCopies(work, pr, publication.notes(), commit);
            if (beforeSubmit.conflict()
                    || !pending.equals(beforeSubmit.pending())
                    || beforeSubmit.pendingComments() != publication.notes().size()
                    || publication.notes().stream().anyMatch(note -> {
                        var copy = complete.get(note.writeKey());
                        return copy == null || !copy.verified();
                    })) return publication.attempted();
            egressGuard.requireDeliveryAllowed("github.submit-feedback-package");
            if (!fence.beforeNotify()) return discarded(work, target, pending, publication, Level.INFO);
            submitting = true;
            execute(work, "SubmitFeedbackReview", Map.of("reviewId", pending));
            var found = findPosted(target, publication);
            return found == null ? publication.attempted() : CopyWriteResult.of(found);
        } catch (OutboundEgressSuppressedException suppressed) {
            throw suppressed;
        } catch (RuntimeException unknown) {
            // A timeout can follow submission; only readback may establish success on the next attempt.
            if (!fenced) {
                var reason = FeedbackDeliveryException.beforeWrite(unknown);
                return InlineCommentWriter.notSent(
                        this,
                        target,
                        publication,
                        reason,
                        reason == CopyNotSentReason.RATE_LIMITED ? Level.INFO : Level.WARN);
            }
            return submitting || staged == null || work == null
                    ? publication.attempted()
                    : discarded(work, target, staged, publication, Level.WARN);
        }
    }

    /**
     * Ends a send that stopped before its submission. Nothing was published, so once GitHub confirms that the pending
     * review is gone, no copy of the package exists.
     */
    private CopyWriteResult discarded(
            GitHubCalls.Access work, CommentTarget target, String review, CommentBatch publication, Level level) {
        return discard(work, review)
                ? InlineCommentWriter.notSent(this, target, publication, CopyNotSentReason.DRAFTS_DISCARDED, level)
                : publication.attempted();
    }

    /** Deletes one of the viewer's pending reviews with its threads. Only a pending review can be deleted. */
    private boolean discard(GitHubCalls.Access reach, String review) {
        try {
            var response = execute(reach, "DeleteFeedbackReview", Map.of("reviewId", review));
            return review.equals(response.field("deletePullRequestReview.pullRequestReview.id")
                    .getValue());
        } catch (RuntimeException unknown) {
            return false;
        }
    }

    @Override
    public @Nullable List<CopyReceipt> findPosted(CommentTarget target, CommentBatch publication) {
        try {
            String commit = commitOid(target);
            if (commit == null) return null;
            var pr = GitHubSummaryWriter.parseSubjectExternalId(targets.subject(target, kind()));
            var reach = gitHub.ofWorkspace(
                    target.item().workspaceId(), target.integration().connectionId(), ConnectionPurpose.STARTED_WRITE);
            var review = reviewLookup(reach, pr, packageMarker(publication), commit, noteMarkers(publication));
            if (review.conflict()) return null;
            if (review.submitted() != null)
                return receipts(publication, review.submitted(), indexCopies(reach, pr, publication.notes(), commit));
            // No submitted review holds the package. A copy is absent only if no submitted review carries its marker.
            // A marker that is there but did not match leaves the copy unknown, never absent. The threads of submitted
            // reviews are their comments. The package's pending review is a private draft: readback deletes it, so a
            // draft that a stop or a crash left never blocks a later package. GitHub deletes only a pending review, so
            // a submission that landed first makes the deletion fail, and the copies stay unknown.
            if (!review.complete()) return null;
            if (review.pending() != null && !discard(reach, review.pending())) return null;
            var seen = review.seen();
            var unknown = new ArrayList<CopyReceipt>();
            var summary = publication.summary();
            if (summary != null && seen.contains(summary.writeMarker()))
                unknown.add(CopyReceipt.attempted(summary.copyId()));
            for (var note : publication.notes())
                if (seen.contains(note.writeMarker())) unknown.add(CopyReceipt.attempted(note.copyId()));
            return List.copyOf(unknown);
        } catch (RuntimeException unknown) {
            return null;
        }
    }

    private ClientGraphQlResponse execute(GitHubCalls.Access reach, String document, Map<String, Object> variables) {
        var write = new GraphQlWrite(egressGuard);
        var request = reach.graphQl(GRAPHQL_TIMEOUT, write).documentName(document);
        variables.forEach(request::variable);
        var response = write.send(request);
        if (response == null || !response.getErrors().isEmpty())
            throw new FeedbackDeliveryException("GitHub did not confirm the review operation");
        return response;
    }

    private ReviewLookup reviewLookup(
            GitHubCalls.Access reach, PrCoordinates pr, String marker, String commit, Set<String> noteMarkers) {
        var watched = new HashSet<>(noteMarkers);
        watched.add(marker);
        var seen = new HashSet<String>();
        boolean complete = true;
        String after = null;
        String pending = null;
        int pendingComments = 0;
        SummaryReceipt submitted = null;
        for (int page = 0; page < MAX_THREAD_PAGES; page++) {
            var variables = new HashMap<String, Object>();
            variables.put("owner", pr.owner());
            variables.put("name", pr.name());
            variables.put("number", pr.number());
            variables.put("first", THREADS_PAGE_SIZE);
            if (after != null) variables.put("after", after);
            var response = execute(reach, "GetFeedbackReviews", variables);
            Map<String, Object> connection =
                    response.field("repository.pullRequest.reviews").getValue();
            if (connection == null
                    || !(connection.get("nodes") instanceof List<?> nodes)
                    || !(connection.get("pageInfo") instanceof Map<?, ?> info))
                throw new FeedbackDeliveryException("GitHub reviews were not read completely");
            for (var value : nodes) {
                if (!(value instanceof Map<?, ?> review)
                        || !(review.get("body") instanceof String body)
                        || !(review.get("id") instanceof String id)
                        || !(review.get("state") instanceof String state))
                    throw new FeedbackDeliveryException("GitHub review identity is incomplete");
                // A submitted review holds the copies that it carries, whoever wrote it; a pending one is a private
                // draft.
                if (!state.equals("PENDING")) complete &= watch(review, body, watched, seen);
                if (!Boolean.TRUE.equals(review.get("viewerDidAuthor"))) continue;
                boolean same = ScmCommentFormatter.carries(body, marker)
                        && review.get("commit") instanceof Map<?, ?> revision
                        && commit.equals(revision.get("oid"));
                if (state.equals("PENDING")) {
                    if (!same
                            || pending != null
                            || !(review.get("comments") instanceof Map<?, ?> comments)
                            || !(comments.get("nodes") instanceof List<?> entries)
                            || !(comments.get("pageInfo") instanceof Map<?, ?> pageInfo)
                            || !Boolean.FALSE.equals(pageInfo.get("hasNextPage"))
                            || entries.size() > noteMarkers.size()
                            || entries.stream()
                                    .anyMatch(entry -> !(entry instanceof Map<?, ?> comment)
                                            || !Boolean.TRUE.equals(comment.get("viewerDidAuthor"))
                                            || !(comment.get("body") instanceof String posted)
                                            || noteMarkers.stream()
                                                    .noneMatch(note -> ScmCommentFormatter.carries(posted, note)))
                            || entries.stream()
                                            .map(entry -> ((Map<?, ?>) entry).get("body"))
                                            .distinct()
                                            .count()
                                    != entries.size()) return new ReviewLookup(null, 0, null, true, Set.of(), false);
                    pending = id;
                    pendingComments = entries.size();
                } else if (same) {
                    if (submitted != null) return new ReviewLookup(null, 0, null, true, Set.of(), false);
                    submitted = new SummaryReceipt(id, review.get("url") instanceof String url ? url : null);
                } else if (body.contains(marker)) return new ReviewLookup(null, 0, null, true, Set.of(), false);
            }
            if (Boolean.FALSE.equals(info.get("hasNextPage")))
                return new ReviewLookup(pending, pendingComments, submitted, false, Set.copyOf(seen), complete);
            if (!Boolean.TRUE.equals(info.get("hasNextPage"))
                    || !(info.get("endCursor") instanceof String next)
                    || next.isBlank()
                    || next.equals(after)) break;
            after = next;
        }
        throw new FeedbackDeliveryException("GitHub review pagination did not reach its end");
    }

    private static List<CopyReceipt> receipts(
            CommentBatch publication, SummaryReceipt review, Map<String, Copy> copies) {
        var receipts = new ArrayList<CopyReceipt>();
        if (publication.summary() != null)
            receipts.add(new CopyReceipt(
                    publication.summary().copyId(),
                    CopyDisposition.PRESERVED_EXISTING,
                    review.externalRef(),
                    review.url(),
                    true,
                    null));
        for (var note : publication.notes()) {
            var copy = copies.get(note.writeKey());
            receipts.add(copy != null && copy.verified() ? copy.preserved(note) : CopyReceipt.attempted(note.copyId()));
        }
        return List.copyOf(receipts);
    }

    /**
     * {@code pendingComments} counts the pending review's own comments, each a distinct expected note. {@code seen}
     * holds the package's markers that a submitted review or its comments carry; {@code complete} says whether every
     * such comment was read.
     */
    private record ReviewLookup(
            @Nullable String pending,
            int pendingComments,
            @Nullable SummaryReceipt submitted,
            boolean conflict,
            Set<String> seen,
            boolean complete) {}

    private static boolean watch(Map<?, ?> review, String body, Set<String> watched, Set<String> seen) {
        watched.stream().filter(body::contains).forEach(seen::add);
        if (!(review.get("comments") instanceof Map<?, ?> comments)
                || !(comments.get("nodes") instanceof List<?> entries)
                || !(comments.get("pageInfo") instanceof Map<?, ?> pageInfo)) return false;
        for (var entry : entries) {
            if (!(entry instanceof Map<?, ?> comment) || !(comment.get("body") instanceof String posted)) return false;
            watched.stream().filter(posted::contains).forEach(seen::add);
        }
        return Boolean.FALSE.equals(pageInfo.get("hasNextPage"));
    }

    /** A review with no summary still needs an identity for its private draft. */
    private static String packageMarker(CommentBatch publication) {
        var summary = publication.summary();
        if (summary != null) return Objects.requireNonNull(summary.writeMarker(), "A package summary has a marker");
        var marker = DeliveryKeys.workMarkerOf(publication.notes().getFirst().writeMarker())
                .orElseThrow();
        if (marker.lane() == null) return DeliveryKeys.actionMarker(marker.key(), "package");
        return DeliveryKeys.workMarker(marker.lane(), Objects.requireNonNull(marker.gen()), marker.key(), "package");
    }

    private static Set<String> noteMarkers(CommentBatch publication) {
        return publication.notes().stream().map(InlineComment::writeMarker).collect(Collectors.toSet());
    }

    // Partial pagination cannot prove absence; retain mismatched copies as conflicts.
    private Map<String, Copy> indexCopies(
            GitHubCalls.Access reach, PrCoordinates pr, List<InlineComment> items, @Nullable String commitOid) {
        if (items.isEmpty()) return Map.of();
        Map<String, InlineComment> expected = new HashMap<>();
        for (InlineComment item : items) {
            expected.putIfAbsent(item.writeKey(), item);
        }
        Map<String, Copy> copies = new LinkedHashMap<>();
        String after = null;
        try {
            for (int page = 1; ; page++) {
                ClientGraphQlResponse response = reach.graphQl(GRAPHQL_TIMEOUT)
                        .documentName("GetPullRequestReviewThreads")
                        .variable("owner", pr.owner())
                        .variable("name", pr.name())
                        .variable("number", pr.number())
                        .variable("first", THREADS_PAGE_SIZE)
                        .variable("after", after)
                        .execute()
                        .block();

                if (response == null
                        || (response.getErrors() != null
                                && !response.getErrors().isEmpty())) {
                    throw new FeedbackDeliveryException("GitHub review-thread lookup returned no answer");
                }

                Map<String, Object> connection =
                        response.field("repository.pullRequest.reviewThreads").getValue();
                if (connection == null
                        || !(connection.get("nodes") instanceof List<?> threads)
                        || !(connection.get("pageInfo") instanceof Map<?, ?> pageInfo)) {
                    throw new FeedbackDeliveryException("GitHub review-thread lookup was incomplete");
                }
                for (Object thread : threads) {
                    indexThread(thread, expected, commitOid, copies);
                }
                Object hasNextPage = pageInfo.get("hasNextPage");
                if (Boolean.FALSE.equals(hasNextPage)) {
                    return copies;
                }
                if (!Boolean.TRUE.equals(hasNextPage)
                        || page == MAX_THREAD_PAGES
                        || !(pageInfo.get("endCursor") instanceof String next)
                        || next.isBlank()
                        || next.equals(after)) {
                    throw new FeedbackDeliveryException("GitHub review-thread pagination did not reach its end");
                }
                after = next;
            }
        } catch (FeedbackDeliveryException e) {
            throw e;
        } catch (Exception e) {
            throw new FeedbackDeliveryException("GitHub review-thread lookup was inconclusive", e);
        }
    }

    private void indexThread(
            @Nullable Object node,
            Map<String, InlineComment> expected,
            @Nullable String commitOid,
            Map<String, Copy> copies) {
        if (!(node instanceof Map<?, ?> thread)
                || !(thread.get("id") instanceof String threadId)
                || !(thread.get("comments") instanceof Map<?, ?> connection)
                || !(connection.get("nodes") instanceof List<?> comments)) {
            throw new FeedbackDeliveryException("A GitHub review thread was not read completely");
        }
        if (comments.isEmpty()
                || !(comments.getFirst() instanceof Map<?, ?> firstComment)
                || !(firstComment.get("body") instanceof String body)
                || !(firstComment.get("id") instanceof String commentId)
                || commentId.isBlank()
                || threadId.isBlank()) {
            throw new FeedbackDeliveryException("A GitHub review comment was not read completely");
        }
        String key = ScmCommentFormatter.lastDeliveryKey(body);
        if (key == null) {
            return;
        }
        InlineComment item = expected.get(key);
        boolean verified = item != null && ours(thread, firstComment, body, item, commitOid);
        String url = firstComment.get("url") instanceof String commentUrl ? commentUrl : null;
        Copy previous = copies.get(key);
        if (verified && (previous == null || !previous.verified())) {
            copies.put(key, new Copy(true, threadId, commentId, url));
        } else if (!verified && previous == null) {
            copies.put(key, new Copy(false, threadId, commentId, url));
        }
    }

    private static boolean ours(
            Map<?, ?> thread, Map<?, ?> comment, String body, InlineComment item, @Nullable String commitOid) {
        CommentAnchor diff = item.anchor();
        if (diff.endLine() == null)
            return Boolean.TRUE.equals(comment.get("viewerDidAuthor"))
                    && "FILE".equals(thread.get("subjectType"))
                    && ScmCommentFormatter.carries(body, item.writeMarker())
                    && diff.path().equals(comment.get("path"))
                    && comment.get("originalCommit") instanceof Map<?, ?> revision
                    && Objects.equals(commitOid, revision.get("oid"));
        if (diff.side() == null) return false;
        Integer startLine = diff.startLine();
        Integer expectedStart = startLine != null && startLine < diff.endLine() ? startLine : null;
        String expectedSide = diff.side() == CommentAnchor.Side.OLD ? "LEFT" : "RIGHT";
        return Boolean.TRUE.equals(comment.get("viewerDidAuthor"))
                && ScmCommentFormatter.carries(body, item.writeMarker())
                && expectedSide.equals(thread.get("diffSide"))
                && (expectedStart == null || expectedSide.equals(thread.get("startDiffSide")))
                && diff.path().equals(comment.get("path"))
                && comment.get("originalLine") instanceof Number line
                && line.intValue() == diff.endLine()
                && Objects.equals(expectedStart, intOrNull(comment.get("originalStartLine")))
                && commitOid != null
                && comment.get("originalCommit") instanceof Map<?, ?> commit
                && commitOid.equals(commit.get("oid"));
    }

    private static @Nullable Integer intOrNull(@Nullable Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static @Nullable String commitOid(CommentTarget target) {
        return target.reachable().head();
    }

    private String postedBody(Footer footer, InlineComment item) {
        return footer.appendLineNotePrompt(CommentText.of(item.body()))
                + "\n"
                + ScmCommentFormatter.provenanceLine(item.provenance())
                + item.writeMarker();
    }

    private record Copy(
            boolean verified,
            String threadId,
            String commentId,
            @Nullable String url) {
        CopyReceipt preserved(InlineComment item) {
            return new CopyReceipt(
                    item.copyId(),
                    CopyDisposition.PRESERVED_EXISTING,
                    commentId,
                    url,
                    true,
                    item.anchor().endLine() == null ? CopyForm.FILE_NOTE : CopyForm.LINE_NOTE,
                    threadId);
        }
    }

    private static Map<String, Object> buildThread(CommentAnchor diff, String body) {
        Map<String, Object> thread = new HashMap<>();
        thread.put("path", diff.path());
        thread.put("body", body);

        if (diff.endLine() == null) {
            thread.put("subjectType", "FILE");
            return thread;
        }
        thread.put("subjectType", "LINE");
        Integer startLine = diff.startLine();
        int endLine = Objects.requireNonNull(diff.endLine(), "A line note requires an end line");
        boolean isMultiLine = startLine != null && startLine < endLine;
        if (isMultiLine) {
            thread.put("startLine", startLine);
            thread.put("line", endLine);
            thread.put("side", diff.side() == CommentAnchor.Side.OLD ? "LEFT" : "RIGHT");
            thread.put("startSide", diff.side() == CommentAnchor.Side.OLD ? "LEFT" : "RIGHT");
        } else {
            thread.put("line", endLine);
            thread.put("side", diff.side() == CommentAnchor.Side.OLD ? "LEFT" : "RIGHT");
        }
        return thread;
    }

    @Override
    public List<CopyUpdateReceipt> retract(CommentTarget target, List<CopyReceipt> copies) {
        return rewrite(target, copies, (copy, original) -> ScmCommentFormatter.withdrawnCopyBody(original));
    }

    @Override
    public @Nullable CopyReceipt confirmEarlierComment(CommentTarget target, CopyReceipt address, String marker) {
        return own.confirm(target.integration(), targets.subject(target, kind()), address, marker);
    }

    @Override
    public List<CopyUpdateReceipt> delete(CommentTarget target, List<CopyReceipt> copies) {
        return own.correct(
                target.integration(), targets.subject(target, kind()), copies, (access, copy, type, original) -> {
                    if (ScmCommentFormatter.lastDeliveryKey(original) == null)
                        return GitHubOwnComments.unverified(copy);
                    egressGuard.requireDeliveryAllowed("github.delete-feedback-copy");
                    var write = new GraphQlWrite(egressGuard);
                    var request = access.graphQl(GRAPHQL_TIMEOUT, write)
                            .document(
                                    "IssueComment".equals(type)
                                            ? "mutation DeletePracticeComment($id:ID!){deleteIssueComment(input:{id:$id}){clientMutationId}}"
                                            : "mutation DeletePracticeLine($id:ID!){deletePullRequestReviewComment(input:{id:$id}){clientMutationId}}")
                            .variable("id", Objects.requireNonNull(copy.externalRef()));
                    var response = write.send(request);
                    // Without a confirmation, the next attempt reads the comment first and finds it gone.
                    return response == null || !response.getErrors().isEmpty()
                            ? CopyUpdateReceipt.transientFailure(copy.copyId(), "Provider did not confirm the deletion")
                            : CopyUpdateReceipt.gone(copy.copyId(), "The provider copy was deleted");
                });
    }

    @Override
    public List<CopyUpdateReceipt> changeWords(
            CommentTarget target, List<CopyReceipt> copies, UnaryOperator<String> words) {
        return own.correctOnItem(
                target.integration(), targets.subject(target, kind()), copies, (access, copy, type, original) -> {
                    if (!"PullRequestReview".equals(type)) return write(access, copy, type, words.apply(original));
                    egressGuard.requireDeliveryAllowed("github.correct-feedback-copy");
                    String review = Objects.requireNonNull(copy.externalRef());
                    var response = execute(
                            access, "UpdateFeedbackReview", Map.of("id", review, "body", words.apply(original)));
                    String id = response.field("updatePullRequestReview.pullRequestReview.id")
                            .getValue();
                    return review.equals(id)
                            ? CopyUpdateReceipt.edited(copy.copyId(), new SummaryReceipt(review, copy.externalUrl()))
                            : CopyUpdateReceipt.transientFailure(
                                    copy.copyId(), "Provider did not confirm the existing copy");
                });
    }

    @Override
    public Optional<String> words(CommentTarget target, CopyReceipt copy) {
        var found = new AtomicReference<String>();
        var read = own.correctOnItem(
                target.integration(),
                targets.subject(target, kind()),
                List.of(copy),
                (access, address, type, original) -> {
                    found.set(original);
                    return GitHubOwnComments.unverified(address);
                });
        return InlineCommentWriter.wordsOf(found.get(), read.getFirst());
    }

    /** The new text of one of the author's own notes, or null when this note does not belong to the copy. */
    @FunctionalInterface
    private interface Rewrite {
        @Nullable
        String body(CopyReceipt copy, String original);
    }

    private List<CopyUpdateReceipt> rewrite(CommentTarget target, List<CopyReceipt> copies, Rewrite rewrite) {
        return own.correct(
                target.integration(), targets.subject(target, kind()), copies, (access, copy, type, original) -> {
                    String rewritten = rewrite.body(copy, original);
                    return rewritten == null
                            ? GitHubOwnComments.unverified(copy)
                            : write(access, copy, type, rewritten);
                });
    }

    private CopyUpdateReceipt write(GitHubCalls.Access access, CopyReceipt copy, String type, String rewritten) {
        String externalRef = Objects.requireNonNull(copy.externalRef());
        egressGuard.requireDeliveryAllowed("github.correct-feedback-copy");
        boolean fileCopy = "IssueComment".equals(type);
        String resultPath = fileCopy
                ? "updateIssueComment.issueComment"
                : "updatePullRequestReviewComment.pullRequestReviewComment";
        var write = new GraphQlWrite(egressGuard);
        var request = access.graphQl(GRAPHQL_TIMEOUT, write)
                .document(
                        fileCopy
                                ? "mutation CorrectPracticeFile($id:ID!,$body:String!){updateIssueComment(input:{id:$id,body:$body}){issueComment{id url}}}"
                                : "mutation CorrectPracticeLine($id:ID!,$body:String!){updatePullRequestReviewComment(input:{pullRequestReviewCommentId:$id,body:$body}){pullRequestReviewComment{id url}}}")
                .variable("id", externalRef)
                .variable("body", rewritten);
        var response = write.send(request);
        if (response == null || !response.getErrors().isEmpty())
            return CopyUpdateReceipt.transientFailure(copy.copyId(), "Provider did not confirm the correction");
        String id = response.field(resultPath + ".id").getValue();
        String url = response.field(resultPath + ".url").getValue();
        return id == null || !id.equals(externalRef)
                ? CopyUpdateReceipt.transientFailure(copy.copyId(), "Provider did not confirm the existing copy")
                : new CopyUpdateReceipt(copy.copyId(), CopyUpdateKind.EDITED, id, url, null);
    }
}
