package de.tum.cit.aet.hephaestus.integration.scm.github.pullrequest;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncResult;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.integration.scm.github.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.integration.scm.github.graphql.model.GHPullRequestReviewConnection;
import de.tum.cit.aet.hephaestus.integration.scm.github.graphql.model.GHPullRequestReviewThreadConnection;
import de.tum.cit.aet.hephaestus.integration.scm.github.issue.dto.EmbeddedCommentsDTO;
import de.tum.cit.aet.hephaestus.integration.scm.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.github.pullrequest.dto.EmbeddedReviewThreadsDTO;
import de.tum.cit.aet.hephaestus.integration.scm.github.pullrequest.dto.EmbeddedReviewsDTO;
import de.tum.cit.aet.hephaestus.integration.scm.github.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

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
    private final TransactionTemplate transactions;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public void read(long workspaceId, Target target) {
        if (clients.isRateLimitCritical(workspaceId)) return;
        String path = target.repositoryPath();
        var repository = GitHubRepositoryNameParser.parse(path).orElseThrow();
        // Neither webhook count includes a review with no inline comments.
        boolean pull = target.pullRequest();
        var response = clients.forScope(workspaceId)
                .documentName(pull ? "GetPullRequestDiscussion" : "GetIssueComments")
                .variable("owner", repository.owner())
                .variable("name", repository.name())
                .variable("number", target.number())
                .variable("first", 50)
                .execute()
                .block(properties.graphqlTimeout());
        if (response == null || !response.isValid() || !response.getErrors().isEmpty()) return;
        clients.trackRateLimit(workspaceId, response);
        String root = pull ? "repository.pullRequest" : "repository.issue";
        var conversation = response.field(root + ".comments");
        if (!whole(conversation.getValue())) return;
        var messages = EmbeddedCommentsDTO.fromConnection(conversation.toEntity(GHIssueCommentConnection.class), path);
        if (messages.comments().size() != messages.totalCount()) return;
        if (!pull) {
            transactions.executeWithoutResult(status -> {
                var issue = issues.findByIdWithRepository(target.id()).orElseThrow();
                if (target.equals(Target.of(issue)) && storeComments(workspaceId, issue, messages))
                    issues.supplyCommentCount(target.id(), messages.totalCount());
            });
            return;
        }
        var decisions = response.field(root + ".reviews");
        var discussion = response.field(root + ".reviewThreads");
        if (!whole(decisions.getValue()) || !whole(discussion.getValue())) return;
        if (!(response.field(root + ".reviewThreads.nodes").getValue() instanceof List<?> nodes)) return;
        for (var node : nodes) {
            if (!(node instanceof Map<?, ?> thread) || !whole(thread.get("comments"))) return;
        }
        var submitted =
                EmbeddedReviewsDTO.fromConnection(decisions.toEntity(GHPullRequestReviewConnection.class), path);
        var inline = EmbeddedReviewThreadsDTO.fromConnection(
                discussion.toEntity(GHPullRequestReviewThreadConnection.class), path);
        if (submitted.reviews().size() != submitted.totalCount()
                || inline.threads().size() != inline.totalCount()) return;
        transactions.executeWithoutResult(status -> {
            var current = pulls.findByIdWithRepository(target.id()).orElseThrow();
            if (!target.equals(Target.of(current)) || !storeComments(workspaceId, current, messages)) return;
            var context = ProcessingContext.forSync(workspaceId, current.requireRepository());
            for (var review : submitted.reviews()) {
                if (reviews.process(review, current.getId(), context) == null) return;
            }
            for (var thread : inline.threads()) {
                var replies = Objects.requireNonNull(thread.commentsConnection());
                if (replies.getTotalCount() == 0) return;
                var stored = threads.processThread(thread, current, workspaceId, SyncResult.Status.COMPLETED);
                if (!stored.whole() || stored.comments() != replies.getTotalCount()) return;
            }
            pulls.recordDiscussionRead(current.getId(), true);
        });
    }

    private boolean storeComments(long workspaceId, Issue work, EmbeddedCommentsDTO messages) {
        var context = ProcessingContext.forSync(workspaceId, work.requireRepository());
        for (var message : messages.comments()) {
            if (comments.process(message, work.getNumber(), context) == null) return false;
        }
        return true;
    }

    // Missing fields can decode to zero or false. Require an explicit last page and every node it counts.
    private static boolean whole(@Nullable Object value) {
        return value instanceof Map<?, ?> connection
                && connection.get("pageInfo") instanceof Map<?, ?> page
                && Boolean.FALSE.equals(page.get("hasNextPage"))
                && connection.get("nodes") instanceof List<?> nodes
                && connection.get("totalCount") instanceof Integer count
                && count == nodes.size()
                && nodes.stream().allMatch(node -> node instanceof Map<?, ?>);
    }
}
