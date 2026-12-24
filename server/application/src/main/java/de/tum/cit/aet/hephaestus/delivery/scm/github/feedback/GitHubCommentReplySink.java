package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ReplyRead;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.delivery.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerPages;
import de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerReader.ReadFailure;
import java.time.Duration;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * {@link ScmCommentReplySink} for GitHub: a comment on the pull request. A pull request conversation has no threads,
 * so the answer is a new comment there. The reply address is {@code owner/repo#number}: a comment payload names the
 * pull request's issue node, not the pull request's own node, so the node is resolved when the answer is posted.
 */
@Component
@ConditionalOnServerRole
@OutboundEgressGateway
public class GitHubCommentReplySink implements ScmCommentReplySink {
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration GRAPHQL_TIMEOUT = Duration.ofSeconds(10);

    private final GitHubCalls gitHub;
    private final GitHubPrNodeIdResolver pullRequestNodes;
    private final OutboundEgressGuard egressGuard;
    private final ScmFeedbackFormatter formatter;

    GitHubCommentReplySink(
            GitHubCalls gitHub,
            GitHubPrNodeIdResolver pullRequestNodes,
            OutboundEgressGuard egressGuard,
            ScmFeedbackFormatter formatter) {
        this.gitHub = gitHub;
        this.pullRequestNodes = pullRequestNodes;
        this.egressGuard = egressGuard;
        this.formatter = formatter;
    }

    /** The reply address of a comment on pull request {@code number} of {@code nameWithOwner}. */
    public static String address(String nameWithOwner, int number) {
        return nameWithOwner + "#" + number;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    private static final String COMMENTS = """
            query CommandReplies($id: ID!, $after: String) {
                node(id: $id) {
                    ... on PullRequest {
                        comments(first: 100, after: $after) {
                            pageInfo { hasNextPage endCursor }
                            nodes { id fullDatabaseId body viewerDidAuthor }
                        }
                    }
                }
            }
            """;

    @Override
    public Target read(long workspaceId, ConnectionPurpose purpose, String address, String command, String marker) {
        var pr = GitHubSummaryWriter.parseSubjectExternalId(address);
        String subject = pullRequestNodes.resolve(workspaceId, purpose, pr.owner(), pr.name(), pr.number());
        var client = gitHub.ofWorkspace(workspaceId, purpose).graphQl(READ_TIMEOUT);
        var read = new ReplyRead(marker);
        WorkMarkerPages.pages(
                after -> {
                    var response = WorkMarkerPages.request(client, COMMENTS, Map.of("id", subject), "after", after);
                    return WorkMarkerPages.graphField(response, "node.comments");
                },
                "hasNextPage",
                "endCursor",
                node -> read.accept(
                        command.equals(String.valueOf(node.get("fullDatabaseId"))),
                        WorkMarkerPages.string(node, "id"),
                        WorkMarkerPages.body(node),
                        node.get("viewerDidAuthor") instanceof Boolean own ? own : null));
        return read.target(subject, null);
    }

    @Override
    public String reply(long workspaceId, long itemId, Target target, String text, String marker) {
        String body = formatter.requestAnswer(workspaceId, itemId, text) + "\n" + marker;
        egressGuard.requireDeliveryAllowed("github.answer-request-comment");
        var write = new GraphQlWrite(egressGuard);
        var request = gitHub.ofWorkspace(workspaceId)
                .graphQl(GRAPHQL_TIMEOUT, write)
                .documentName("AddPullRequestComment")
                .variable("subjectId", target.subject())
                .variable("body", body);
        var response = write.send(request);
        if (response == null
                || !response.isValid()
                || !response.getErrors().isEmpty()
                || !(response.field("addComment.commentEdge.node.id").getValue() instanceof String id)
                || id.isBlank()) throw new ReadFailure("missing-reply-receipt");
        return id;
    }
}
