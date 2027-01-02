package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.PullRequestWithReviewThreads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.ReviewRead;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;

/**
 * Stores the pages of pull requests that the sync and the history read. A page holds the start of each pull request's
 * reviews, review threads and comments. {@link #finish} reads the lists that go on after it.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GitHubPullRequestPages {

    private final GitHubPullRequestProcessor pullRequestProcessor;
    private final GitHubTimelineRecorder timelines;
    private final GitHubClosingIssueClient closingIssueClient;
    private final GitHubIssueCommentProcessor commentProcessor;
    private final GitHubIssueCommentSyncService commentSync;
    private final GitHubPullRequestReviewProcessor reviewProcessor;
    private final GitHubPullRequestReviewSyncService reviewSync;
    private final GitHubPullRequestReviewCommentSyncService threadSync;
    private final PullRequestRepository pullRequestRepository;
    private final SourceWrites sourceWrites;
    private final GitHubExceptionClassifier exceptionClassifier;

    /** In the order of the reads: a comment of a thread names its review, so the reviews come first. */
    private enum DiscussionList {
        REVIEWS,
        THREADS,
        COMMENTS
    }

    private record ListToFinish(
            long pullRequestId,
            DiscussionList list,
            String cursor,
            @Nullable ReviewRead decisions) {}

    /** The pages of one pass: the lists that go on after them, and what the pass read of each discussion. */
    public static final class Pass {
        private final boolean startsReviews;
        private final DiscussionReads reads = new DiscussionReads();
        private final List<ListToFinish> lists = new ArrayList<>();

        private Pass(boolean startsReviews) {
            this.startsReviews = startsReviews;
        }

        /** A review command in a comment that this pass is the first to store starts a review. */
        public static Pass ofSync() {
            return new Pass(true);
        }

        /** The history stores old comments, so a review command in them starts no review. */
        public static Pass ofHistory() {
            return new Pass(false);
        }

        /** The worst end of the discussion reads. */
        public SyncResult.Status status() {
            return reads.status();
        }

        void stop(SyncResult.Status status) {
            reads.stop(status);
        }
    }

    /** A page with everything that GitHub is asked for before it is stored. */
    public record Page(List<PullRequestWithReviewThreads> pullRequests, Map<String, SyncResult.Status> threadReads) {}

    /**
     * @param entries the comments, reviews and review comments
     * @param lowest  the lowest number stored, or 0
     * @param highest the highest number stored, or 0
     */
    public record Stored(int pullRequests, int entries, int lowest, int highest) {}

    /** Reads the rest of the closing references and thread comments, with no transaction open. */
    public Page complete(long workspaceId, GHPullRequestConnection connection, ClientGraphQlResponse response) {
        omitUnansweredRollups(connection, response);
        List<PullRequestWithReviewThreads> pullRequests = new ArrayList<>();
        Map<String, SyncResult.Status> threadReads = new HashMap<>();
        int index = 0;
        for (var node : connection.getNodes()) {
            String path = "repository.pullRequests.nodes[" + index++ + "].reviews";
            boolean answered = response.getErrors().stream()
                    .map(ResponseError::getPath)
                    .noneMatch(error -> error == null || error.startsWith(path));
            closingIssueClient.completeReferences(workspaceId, node);
            var pull = PullRequestWithReviewThreads.fromPullRequest(node, answered);
            if (pull == null || pull.pullRequest() == null) continue;
            pullRequests.add(pull);
            for (var thread : pull.embeddedReviewThreads().threads()) {
                threadReads.put(thread.nodeId(), threadSync.completeThreadComments(thread, workspaceId));
            }
        }
        return new Page(pullRequests, threadReads);
    }

    /** Stores a page. The caller runs it in its fenced write, where the history also saves its cursor. */
    public Stored store(SourceGrant grant, Page page, ProcessingContext context, Pass pass) {
        int stored = 0;
        int entries = 0;
        int lowest = Integer.MAX_VALUE;
        int highest = 0;
        for (var pull : page.pullRequests()) {
            PullRequest entity = pullRequestProcessor.process(pull.pullRequest(), context);
            if (entity == null) continue;
            timelines.record(entity, pull.timeline(), context);
            stored++;
            lowest = Math.min(lowest, entity.getNumber());
            highest = Math.max(highest, entity.getNumber());
            entries += storeDiscussion(grant, pull, page.threadReads(), entity, context, pass);
        }
        return new Stored(stored, entries, stored == 0 ? 0 : lowest, highest);
    }

    private int storeDiscussion(
            SourceGrant grant,
            PullRequestWithReviewThreads pull,
            Map<String, SyncResult.Status> threadReads,
            PullRequest entity,
            ProcessingContext context,
            Pass pass) {
        long id = Objects.requireNonNull(entity.getId());
        int entries = 0;

        // The issue list of GitHub leaves out pull requests, so only this page brings their comments.
        var comments = pull.embeddedComments();
        var head = pull.pullRequest().head();
        var read = pass.startsReviews
                ? new CommentRead(
                        head == null ? null : head.sha(),
                        true,
                        grant.connection().connectionId())
                : CommentRead.UNCONFIRMED;
        for (var comment : comments.comments()) {
            if (commentProcessor.process(comment, entity.getNumber(), context, read) != null) entries++;
        }

        var reviews = pull.embeddedReviews();
        var decisions = new ReviewRead(context.observedAt());
        decisions.page(reviews.totalCount());
        for (var review : reviews.reviews()) {
            boolean stored = reviewProcessor.process(review, id, context) != null;
            decisions.stored(review.nodeId(), stored && review.state() != null);
            if (stored) entries++;
        }
        if (!reviews.needsPagination()) {
            decisions.finish();
            var wholeAt = decisions.wholeAt();
            if (wholeAt != null) pullRequestRepository.recordReviewsRead(id, wholeAt);
        }

        var threads = pull.embeddedReviewThreads();
        boolean threadsWhole = true;
        for (var thread : threads.threads()) {
            var stored = threadSync.processThread(
                    thread,
                    entity,
                    grant.workspaceId(),
                    threadReads.getOrDefault(thread.nodeId(), SyncResult.Status.COMPLETED));
            entries += stored.comments();
            threadsWhole &= stored.whole();
            if (!stored.whole()) pass.reads.stop(id, stored.read());
        }

        if (reviews.needsPagination()) {
            if (reviews.endCursor() == null || reviews.endCursor().isBlank()) {
                threadsWhole = false;
                pass.reads.stop(id, SyncResult.Status.COMPLETED_WITH_WARNINGS);
            } else {
                // A rolled-back first page cannot contribute to a later proof of the whole review list.
                TransactionCallbacks.afterCommit(() -> pass.lists.add(new ListToFinish(
                        id, DiscussionList.REVIEWS, Objects.requireNonNull(reviews.endCursor()), decisions)));
            }
        }
        if (threads.needsPagination()) open(pass, id, DiscussionList.THREADS, threads.endCursor());
        if (comments.needsPagination()) open(pass, id, DiscussionList.COMMENTS, comments.endCursor());
        pass.reads.start(
                pullRequestRepository,
                id,
                threadsWhole,
                comments.needsPagination(),
                reviews.needsPagination(),
                threads.needsPagination());
        return entries;
    }

    private static void open(Pass pass, long id, DiscussionList list, @Nullable String cursor) {
        pass.lists.add(new ListToFinish(id, list, Objects.requireNonNull(cursor), null));
    }

    /**
     * Reads the lists that go on after the pages of the pass, with no transaction open. A list that stops leaves its
     * discussion recorded as partial, and the others are still read, unless GitHub's limit or the installation ends
     * the pass.
     *
     * @return the number of comments, reviews and review comments stored
     */
    public int finish(SourceGrant grant, Pass pass) {
        int entries = 0;
        for (var open : pass.lists.stream()
                .sorted(Comparator.comparing(ListToFinish::list))
                .toList()) {
            if (Thread.currentThread().isInterrupted() || pass.reads.rateLimited()) break;
            // The page's transaction can have been rolled back after it named the list.
            var pull = pullRequestRepository
                    .findByIdWithRepository(open.pullRequestId())
                    .orElse(null);
            if (pull == null) continue;
            try {
                var read = finish(grant.workspaceId(), pull, open, pass);
                entries += read.count();
                pass.reads.record(open.pullRequestId(), read);
            } catch (RuntimeException failure) {
                settleIfStopped(grant, pass, failure);
                exceptionClassifier.recordFailure(failure);
                log.warn(
                        "Could not finish a list of a pull request: list={}, repositoryId={}, number={}, error={}",
                        open.list(),
                        pull.getRepository().getId(),
                        pull.getNumber(),
                        failure.getClass().getSimpleName());
                pass.reads.record(open.pullRequestId(), SyncResult.abortedError(0));
            }
        }
        settle(grant, pass);
        return entries;
    }

    /** Throws a failure that ends the pass. The end of the installation first settles what the pass has read. */
    private void settleIfStopped(SourceGrant grant, Pass pass, RuntimeException failure) {
        try {
            rethrowIfStopped(failure);
        } catch (InstallationNotFoundException | InstallationRefusedException stop) {
            settle(grant, pass);
            throw stop;
        }
    }

    private SyncResult finish(long workspaceId, PullRequest pull, ListToFinish open, Pass pass) {
        return switch (open.list()) {
            case REVIEWS ->
                reviewSync.syncRemainingReviews(
                        workspaceId, pull, open.cursor(), Objects.requireNonNull(open.decisions()));
            case THREADS -> threadSync.syncRemainingThreads(workspaceId, pull, open.cursor());
            case COMMENTS -> commentSync.syncRemainingComments(workspaceId, pull, open.cursor(), pass.startsReviews);
        };
    }

    private void settle(SourceGrant grant, Pass pass) {
        sourceWrites.write(grant, () -> {
            pass.reads.settle(pullRequestRepository);
            for (var open : pass.lists) {
                if (open.decisions() == null) continue;
                var wholeAt = open.decisions().wholeAt();
                if (wholeAt != null) pullRequestRepository.recordReviewsRead(open.pullRequestId(), wholeAt);
            }
            return null;
        });
    }

    /** Matches errors to the original page positions, before a node is skipped or converted. */
    private static void omitUnansweredRollups(GHPullRequestConnection page, ClientGraphQlResponse response) {
        var errors = response.getErrors();
        if (errors.isEmpty()) return;
        int index = 0;
        for (var pull : page.getNodes()) {
            omitUnansweredRollup(
                    pull,
                    "repository.pullRequests.nodes[" + index++ + "]",
                    errors.stream().map(ResponseError::getPath));
        }
    }

    /** The queries read only the head node. Keep totalCount even when GitHub could not answer for its checks. */
    static void omitUnansweredRollup(
            @Nullable GHPullRequest pull, String path, Stream<? extends @Nullable String> errors) {
        if (pull == null || pull.getCommits() == null) return;
        String rollup = path + ".commits.nodes[0].commit.statusCheckRollup";
        if (errors.anyMatch(error -> rollup.equals(error) || (rollup + ".state").equals(error))) {
            pull.getCommits().setNodes(List.of());
        }
    }
}
