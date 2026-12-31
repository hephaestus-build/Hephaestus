package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewThreadConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.Issue;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.EmbeddedCommentsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.EmbeddedReviewThreadsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.EmbeddedReviewsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubDiscussionReader implements ScmDiscussionSource {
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
        String path = target.repositoryPath();
        var repository = GitHubRepositoryNameParser.parse(path).orElseThrow();
        // Neither webhook count includes a review with no inline comments.
        boolean pull = target.pullRequest();
        var grant = sourceWrites
                .find(workspaceId, IntegrationKind.GITHUB, connectionId)
                .orElse(null);
        if (grant == null || grant.connection().connectionId() != connectionId)
            return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
        var seen = pull ? pulls.discussionVersion(target.id()) : Optional.<String>empty();
        var response = clients.forConnection(workspaceId, grant.connection(), properties.graphqlTimeout())
                .documentName(pull ? "GetPullRequestDiscussion" : "GetIssueComments")
                .variable("owner", repository.owner())
                .variable("name", repository.name())
                .variable("number", target.number())
                .variable("first", 50)
                .execute()
                .block();
        if (response == null) return ScmDiscussionRead.providerError("no response");
        String refusal = ScmGraphQlRead.refusal(response);
        if (refusal != null)
            return ScmGraphQlRead.rateLimited(response)
                    ? ScmDiscussionRead.of(Outcome.RATE_LIMITED)
                    : ScmDiscussionRead.providerError(refusal);
        String root = pull ? "repository.pullRequest" : "repository.issue";
        var conversation = response.field(root + ".comments");
        var coverage = page("comments", conversation.getValue());
        if (coverage.outcome() != Outcome.WHOLE) return coverage;
        var messages = EmbeddedCommentsDTO.fromConnection(conversation.toEntity(GHIssueCommentConnection.class), path);
        if (messages.comments().size() != messages.totalCount()) return ScmDiscussionRead.of(Outcome.COUNT_MISMATCH);
        if (!pull) {
            return store(grant, () -> {
                // Locked before its comments below, in the order the issue sync takes the locks.
                issues.lockByRepositoryIdAndNumber(target.repositoryId(), target.number());
                var issue =
                        issues.findDiscussionTarget(workspaceId, target.id()).orElse(null);
                if (issue == null || !target.equals(target(issue))) return Outcome.NOT_ADMITTED;
                if (!storeComments(workspaceId, issue, messages, CommentRead.UNCONFIRMED))
                    return Outcome.NOTE_NOT_STORED;
                return issue.getCommentsCount() != null
                                || issues.supplyCommentCount(workspaceId, target.id(), messages.totalCount()) == 1
                        ? Outcome.WHOLE
                        : Outcome.NOT_ADMITTED;
            });
        }
        var decisions = response.field(root + ".reviews");
        var discussion = response.field(root + ".reviewThreads");
        coverage = page("reviews", decisions.getValue());
        if (coverage.outcome() != Outcome.WHOLE) return coverage;
        coverage = page("reviewThreads", discussion.getValue());
        if (coverage.outcome() != Outcome.WHOLE) return coverage;
        if (!(response.field(root + ".reviewThreads.nodes").getValue() instanceof List<?> nodes))
            return ScmDiscussionRead.providerError("unreadable reviewThreads.nodes");
        for (var node : nodes) {
            if (!(node instanceof Map<?, ?> thread))
                return ScmDiscussionRead.providerError("unreadable node in reviewThreads.nodes");
            coverage = page("reviewThreads.nodes.comments", thread.get("comments"));
            if (coverage.outcome() != Outcome.WHOLE) return coverage;
        }
        var submitted =
                EmbeddedReviewsDTO.fromConnection(decisions.toEntity(GHPullRequestReviewConnection.class), path);
        var inline = EmbeddedReviewThreadsDTO.fromConnection(
                discussion.toEntity(GHPullRequestReviewThreadConnection.class), path);
        if (submitted.reviews().size() != submitted.totalCount()
                || inline.threads().size() != inline.totalCount()) return ScmDiscussionRead.of(Outcome.COUNT_MISMATCH);
        return store(grant, () -> {
            // Locked before its comments below, in the order the pull request sync takes the locks.
            pulls.lockById(target.id());
            if (seen.isEmpty() || !seen.equals(pulls.discussionVersion(target.id()))) return Outcome.NOT_ADMITTED;
            var work = issues.findDiscussionTarget(workspaceId, target.id()).orElse(null);
            if (!(work instanceof PullRequest current) || !target.equals(target(current))) return Outcome.NOT_ADMITTED;
            var outcome = storeDiscussion(
                    workspaceId,
                    connectionId,
                    current,
                    messages,
                    submitted,
                    inline,
                    response.field(root + ".headRefOid").getValue() instanceof String head ? head : null);
            return pulls.recordCapturedDiscussionRead(workspaceId, target.id(), outcome == Outcome.WHOLE) == 1
                    ? outcome
                    : Outcome.NOT_ADMITTED;
        });
    }

    private static Target target(Issue work) {
        var repository = work.requireRepository();
        return new Target(
                work.getId(),
                work.getNumber(),
                work instanceof PullRequest,
                repository.getNameWithOwner(),
                repository.getId());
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
            EmbeddedCommentsDTO messages,
            EmbeddedReviewsDTO submitted,
            EmbeddedReviewThreadsDTO inline,
            @Nullable String head) {
        if (!storeComments(workspaceId, current, messages, new CommentRead(head, true, connectionId)))
            return Outcome.NOTE_NOT_STORED;
        var context = ProcessingContext.forSync(workspaceId, current.requireRepository(), IdentityProviderType.GITHUB);
        for (var review : submitted.reviews()) {
            if (reviews.process(review, current.getId(), context) == null) return Outcome.NOTE_NOT_STORED;
        }
        for (var thread : inline.threads()) {
            var replies = Objects.requireNonNull(thread.commentsConnection());
            if (replies.getTotalCount() == 0) return Outcome.NOTE_NOT_STORED;
            var stored = threads.processThread(thread, current, workspaceId, SyncResult.Status.COMPLETED);
            if (!stored.whole() || stored.comments() != replies.getTotalCount()) return Outcome.NOTE_NOT_STORED;
        }
        return Outcome.WHOLE;
    }

    private boolean storeComments(long workspaceId, Issue work, EmbeddedCommentsDTO messages, CommentRead read) {
        var context = ProcessingContext.forSync(workspaceId, work.requireRepository(), IdentityProviderType.GITHUB);
        for (var message : messages.comments()) {
            if (comments.process(message, work.getNumber(), context, read) == null) return false;
        }
        return true;
    }

    // Missing fields can decode to zero or false. Require an explicit last page and every node it counts.
    private static ScmDiscussionRead page(String list, @Nullable Object value) {
        if (!(value instanceof Map<?, ?> connection)) return ScmDiscussionRead.providerError("unreadable " + list);
        if (!(connection.get("pageInfo") instanceof Map<?, ?> page)
                || !(page.get("hasNextPage") instanceof Boolean more))
            return ScmDiscussionRead.providerError("unreadable " + list + ".pageInfo.hasNextPage");
        if (more) return ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES);
        if (!(connection.get("nodes") instanceof List<?> nodes))
            return ScmDiscussionRead.providerError("unreadable " + list + ".nodes");
        long count = count(connection.get("totalCount"));
        if (count < 0) return ScmDiscussionRead.providerError("unreadable " + list + ".totalCount");
        if (nodes.stream().anyMatch(node -> !(node instanceof Map<?, ?>)))
            return ScmDiscussionRead.providerError("unreadable node in " + list + ".nodes");
        return ScmDiscussionRead.of(count == nodes.size() ? Outcome.WHOLE : Outcome.COUNT_MISMATCH);
    }

    /** The count, or -1 without one. The mapper for GitHub reads each whole number of an untyped answer as a long. */
    private static long count(@Nullable Object value) {
        return value instanceof Long || value instanceof Integer ? ((Number) value).longValue() : -1;
    }
}
