package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewCommentConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewThreadConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.EmbeddedCommentsDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.EmbeddedReviewThreadsDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.EmbeddedReviewsDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubReviewThreadDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.dto.GitHubPullRequestReviewEventDTO.GitHubReviewDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubDiscussionReader implements ScmDiscussionSource {
    private static final int PAGE = 50;
    private static final int THREAD_PAGE = 100;
    /** Bounds one capture. A discussion that needs more requests stays partial and names its missing pages. */
    private static final int MAX_REQUESTS = 200;

    private final GitHubGraphQlClientProvider clients;
    private final GitHubSyncProperties properties;
    private final GitHubIssueCommentProcessor comments;
    private final GitHubPullRequestReviewProcessor reviews;
    private final GitHubPullRequestReviewCommentSyncService threads;
    private final PullRequestRepository pulls;
    private final IssueRepository issues;
    private final SourceWrites sourceWrites;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public ScmDiscussionRead read(long workspaceId, long connectionId, Target target) {
        return WorkReadTarget.withConnection(
                workspaceId, connectionId, () -> readDiscussion(workspaceId, connectionId, target));
    }

    private ScmDiscussionRead readDiscussion(long workspaceId, long connectionId, Target target) {
        if (clients.isRateLimitCritical(workspaceId)) return ScmDiscussionRead.of(Outcome.RATE_LIMITED);
        var repository =
                GitHubRepositoryNameParser.parse(target.repositoryPath()).orElseThrow();
        // Neither webhook count includes a review with no inline comments.
        boolean pull = target.pullRequest();
        var grant = sourceWrites
                .find(workspaceId, IntegrationKind.GITHUB, connectionId)
                .orElse(null);
        if (grant == null || grant.connection().connectionId() != connectionId)
            return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
        var ask = new Requests(
                workspaceId, clients.forConnection(workspaceId, grant.connection(), properties.graphqlTimeout()));
        return pull
                ? readPullRequest(ask, grant, connectionId, target, repository)
                : readIssue(ask, grant, target, repository);
    }

    private ScmDiscussionRead readIssue(
            Requests ask, SourceGrant grant, Target target, RepositoryOwnerAndName repository) {
        long workspaceId = ask.workspaceId;
        var messages = new Pages<GitHubCommentDTO>("comments");
        while (messages.open) {
            var answer = ask.next(client ->
                    discussion(client, "GetIssueComments", target, repository).variable("after", messages.cursor));
            if (answer.stopped() != null) return answer.stopped();
            var response = answer.response();
            var stopped = addComments(messages, response, "repository.issue.comments", target.repositoryPath());
            if (stopped != null) return stopped;
        }
        return store(grant, () -> {
            // Locked before its comments below, in the order the issue sync takes the locks.
            issues.lockByRepositoryIdAndNumber(target.repositoryId(), target.number());
            var issue = issues.findDiscussionTarget(workspaceId, target.id()).orElse(null);
            if (issue == null || !target.equals(target(issue))) return Outcome.NOT_ADMITTED;
            if (!storeComments(workspaceId, issue, messages.items, CommentRead.UNCONFIRMED))
                return Outcome.NOTE_NOT_STORED;
            return issue.getCommentsCount() != null
                            || issues.supplyCommentCount(workspaceId, target.id(), messages.items.size()) == 1
                    ? Outcome.WHOLE
                    : Outcome.NOT_ADMITTED;
        });
    }

    private ScmDiscussionRead readPullRequest(
            Requests ask, SourceGrant grant, long connectionId, Target target, RepositoryOwnerAndName repository) {
        long workspaceId = ask.workspaceId;
        var seen = pulls.discussionVersion(target.id());
        Instant started = Instant.now();
        String path = target.repositoryPath();
        String root = "repository.pullRequest";
        var messages = new Pages<GitHubCommentDTO>("comments");
        var submitted = new Pages<GitHubReviewDTO>("reviews");
        var inline = new Pages<GitHubReviewThreadDTO>("reviewThreads");
        var heads = new HashSet<@Nullable Object>();
        while (messages.open || submitted.open || inline.open) {
            var answer = ask.next(client -> discussion(client, "GetPullRequestDiscussion", target, repository)
                    .variable("withComments", messages.open)
                    .variable("commentsAfter", messages.cursor)
                    .variable("withReviews", submitted.open)
                    .variable("reviewsAfter", submitted.cursor)
                    .variable("withThreads", inline.open)
                    .variable("threadsAfter", inline.cursor));
            if (answer.stopped() != null) return answer.stopped();
            var response = answer.response();
            heads.add(response.field(root + ".headRefOid").getValue());
            if (messages.open) {
                var stopped = addComments(messages, response, root + ".comments", path);
                if (stopped != null) return stopped;
            }
            if (submitted.open) {
                var page = response.field(root + ".reviews");
                var stopped = submitted.add(
                        page.getValue(),
                        () -> EmbeddedReviewsDTO.fromConnection(
                                        page.toEntity(GHPullRequestReviewConnection.class), true)
                                .reviews());
                if (stopped != null) return stopped;
            }
            if (inline.open) {
                var page = response.field(root + ".reviewThreads");
                var stopped = inline.add(
                        page.getValue(),
                        () -> EmbeddedReviewThreadsDTO.fromConnection(
                                        page.toEntity(GHPullRequestReviewThreadConnection.class), path)
                                .threads());
                if (stopped != null) return stopped;
                if (!(response.field(root + ".reviewThreads.nodes").getValue() instanceof List<?> nodes))
                    return ScmDiscussionRead.providerError("unreadable reviewThreads.nodes");
                for (int i = 0; i < nodes.size(); i++) {
                    var thread = inline.items.get(inline.items.size() - nodes.size() + i);
                    stopped = readThread(ask, thread, nodes.get(i) instanceof Map<?, ?> node ? node : Map.of());
                    if (stopped != null) return stopped;
                }
            }
        }
        // A push between two pages leaves no single head that was read with every comment.
        String head = heads.size() == 1 && heads.iterator().next() instanceof String only ? only : null;
        return store(grant, () -> {
            // Locked before its comments below, in the order the pull request sync takes the locks.
            pulls.lockById(target.id());
            if (seen.isEmpty() || !seen.equals(pulls.discussionVersion(target.id()))) return Outcome.NOT_ADMITTED;
            var current = pulls.findDiscussionTarget(workspaceId, target.id()).orElse(null);
            if (current == null || !target.equals(target(current))) return Outcome.NOT_ADMITTED;
            var outcome = storeDiscussion(
                    workspaceId, connectionId, current, messages.items, submitted.items, inline.items, head);
            if (pulls.recordCapturedDiscussionRead(workspaceId, target.id(), outcome == Outcome.WHOLE) != 1)
                return Outcome.NOT_ADMITTED;
            if (outcome == Outcome.WHOLE) pulls.recordReviewsRead(target.id(), started);
            return outcome;
        });
    }

    private static Target target(GitHubWork work) {
        var repository = work.getRepository();
        return new Target(
                work.getId(),
                work.getNumber(),
                work.isPullRequest(),
                repository.getNameWithOwner(),
                repository.getId());
    }

    /** Reads the comments of one thread to its end and leaves all of them in its connection. */
    private static @Nullable ScmDiscussionRead readThread(Requests ask, GitHubReviewThreadDTO thread, Map<?, ?> node) {
        var connection = thread.commentsConnection();
        var replies = new Pages<GHPullRequestReviewComment>("reviewThreads.nodes.comments");
        var stopped = replies.add(
                node.get("comments"),
                () -> connection == null || connection.getNodes() == null ? List.of() : connection.getNodes());
        if (stopped != null) return stopped;
        while (replies.open) {
            var answer = ask.next(client -> client.documentName("GetThreadComments")
                    .variable("threadId", thread.nodeId())
                    .variable("first", THREAD_PAGE)
                    .variable("after", replies.cursor));
            if (answer.stopped() != null) return answer.stopped();
            var page = answer.response().field("node.comments");
            stopped = replies.add(
                    page.getValue(),
                    () -> Objects.requireNonNull(page.toEntity(GHPullRequestReviewCommentConnection.class))
                            .getNodes());
            if (stopped != null) return stopped;
        }
        Objects.requireNonNull(connection).setNodes(replies.items);
        connection.setTotalCount(replies.items.size());
        return null;
    }

    private static @Nullable ScmDiscussionRead addComments(
            Pages<GitHubCommentDTO> messages, ClientGraphQlResponse response, String field, String path) {
        var page = response.field(field);
        return messages.add(
                page.getValue(),
                () -> EmbeddedCommentsDTO.fromConnection(page.toEntity(GHIssueCommentConnection.class), path)
                        .comments());
    }

    private static GraphQlClient.RequestSpec discussion(
            HttpGraphQlClient client, String document, Target target, RepositoryOwnerAndName repository) {
        return client.documentName(document)
                .variable("owner", repository.owner())
                .variable("name", repository.name())
                .variable("number", target.number())
                .variable("first", PAGE);
    }

    private record Answer(
            @Nullable ClientGraphQlResponse whole, @Nullable ScmDiscussionRead stopped) {
        ClientGraphQlResponse response() {
            return Objects.requireNonNull(whole);
        }
    }

    /** The requests of one read. They share the client of its connection and one limit. */
    private final class Requests {
        private final long workspaceId;
        private final HttpGraphQlClient client;
        private int sent;

        Requests(long workspaceId, HttpGraphQlClient client) {
            this.workspaceId = workspaceId;
            this.client = client;
        }

        Answer next(Function<HttpGraphQlClient, GraphQlClient.RequestSpec> request) {
            if (sent > 0 && clients.isRateLimitCritical(workspaceId)) return stop(Outcome.RATE_LIMITED);
            if (sent++ >= MAX_REQUESTS) return stop(Outcome.PARTIAL_MORE_PAGES);
            var response = request.apply(client).execute().block();
            if (response == null) return new Answer(null, ScmDiscussionRead.providerError("no response"));
            String refusal = ScmGraphQlRead.refusal(response);
            if (refusal == null) return new Answer(response, null);
            return ScmGraphQlRead.rateLimited(response)
                    ? stop(Outcome.RATE_LIMITED)
                    : new Answer(null, ScmDiscussionRead.providerError(refusal));
        }

        private static Answer stop(Outcome outcome) {
            return new Answer(null, ScmDiscussionRead.of(outcome));
        }
    }

    private ScmDiscussionRead store(SourceGrant grant, Supplier<Outcome> write) {
        try {
            return ScmDiscussionRead.of(sourceWrites.write(grant, write));
        } catch (ConnectionEndedException e) {
            return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
        }
    }

    private Outcome storeDiscussion(
            long workspaceId,
            long connectionId,
            PullRequest current,
            List<GitHubCommentDTO> messages,
            List<GitHubReviewDTO> submitted,
            List<GitHubReviewThreadDTO> inline,
            @Nullable String head) {
        if (!storeComments(workspaceId, current, messages, new CommentRead(head, true, connectionId)))
            return Outcome.NOTE_NOT_STORED;
        var context = ProcessingContext.forSync(workspaceId, current.getRepository(), IdentityProviderType.GITHUB);
        for (var review : submitted) {
            if (reviews.process(review, current.getId(), context) == null) return Outcome.NOTE_NOT_STORED;
        }
        for (var thread : inline) {
            var replies = Objects.requireNonNull(thread.commentsConnection());
            if (replies.getTotalCount() == 0) return Outcome.NOTE_NOT_STORED;
            var stored = threads.processThread(thread, current, workspaceId, SyncResult.Status.COMPLETED);
            if (!stored.whole() || stored.comments() != replies.getTotalCount()) return Outcome.NOTE_NOT_STORED;
        }
        return Outcome.WHOLE;
    }

    private boolean storeComments(
            long workspaceId, GitHubWork work, List<GitHubCommentDTO> messages, CommentRead read) {
        var context = ProcessingContext.forSync(workspaceId, work.getRepository(), IdentityProviderType.GITHUB);
        for (var message : messages) {
            if (comments.process(message, work.getNumber(), context, read) == null) return false;
        }
        return true;
    }

    /**
     * One list, read until GitHub reports its last page. Missing fields can decode to zero or false, so the end needs an
     * explicit last page and as many different nodes as GitHub counts on it.
     */
    private static final class Pages<T> {
        private final String name;
        private final List<T> items = new ArrayList<>();
        private final Set<Object> ids = new HashSet<>();
        private final Set<String> cursors = new HashSet<>();
        private @Nullable String cursor;
        private boolean open = true;

        Pages(String name) {
            this.name = name;
        }

        /** Adds one page. Returns why the list cannot be whole, or null. */
        @Nullable
        ScmDiscussionRead add(@Nullable Object value, Supplier<List<T>> parsed) {
            if (!(value instanceof Map<?, ?> connection)) return ScmDiscussionRead.providerError("unreadable " + name);
            if (!(connection.get("pageInfo") instanceof Map<?, ?> page)
                    || !(page.get("hasNextPage") instanceof Boolean more))
                return ScmDiscussionRead.providerError("unreadable " + name + ".pageInfo.hasNextPage");
            if (!(connection.get("nodes") instanceof List<?> nodes))
                return ScmDiscussionRead.providerError("unreadable " + name + ".nodes");
            long count = count(connection.get("totalCount"));
            if (count < 0) return ScmDiscussionRead.providerError("unreadable " + name + ".totalCount");
            for (var node : nodes) {
                if (!(node instanceof Map<?, ?> fields))
                    return ScmDiscussionRead.providerError("unreadable node in " + name + ".nodes");
                // A list that changed between two pages can repeat a node and hide the one that it moved.
                if (!(fields.get("id") instanceof String id) || !ids.add(id))
                    return ScmDiscussionRead.of(Outcome.COUNT_MISMATCH);
            }
            items.addAll(parsed.get());
            if (more) {
                // Without a new cursor the next answer would repeat this page.
                cursor = page.get("endCursor") instanceof String next ? next : null;
                return cursor != null && cursors.add(cursor) ? null : ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES);
            }
            open = false;
            return count == ids.size() && count == items.size() ? null : ScmDiscussionRead.of(Outcome.COUNT_MISMATCH);
        }
    }

    /** The count, or -1 without one. The mapper for GitHub reads each whole number of an untyped answer as a long. */
    private static long count(@Nullable Object value) {
        return value instanceof Long || value instanceof Integer ? ((Number) value).longValue() : -1;
    }
}
