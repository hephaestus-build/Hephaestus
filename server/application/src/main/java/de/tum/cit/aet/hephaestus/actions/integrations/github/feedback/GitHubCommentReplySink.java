package de.tum.cit.aet.hephaestus.actions.integrations.github.feedback;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.ReplyScan;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.WorkMarkerPages;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.WorkMarkerReader.ReadFailure;
import de.tum.cit.aet.hephaestus.actions.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.actions.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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

    GitHubCommentReplySink(
            GitHubCalls gitHub, GitHubPrNodeIdResolver pullRequestNodes, OutboundEgressGuard egressGuard) {
        this.gitHub = gitHub;
        this.pullRequestNodes = pullRequestNodes;
        this.egressGuard = egressGuard;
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
    public Target read(
            long workspaceId,
            long connectionId,
            ConnectionPurpose purpose,
            String address,
            String command,
            String marker) {
        var pr = GitHubSummaryWriter.parseSubjectExternalId(address);
        var access = gitHub.ofWorkspace(workspaceId, connectionId, purpose);
        String subject = pullRequestNodes.resolve(access, pr.owner(), pr.name(), pr.number());
        var client = access.graphQl(READ_TIMEOUT);
        var read = new ReplyScan(marker);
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
    public String reply(long workspaceId, long connectionId, Target target, String body) {
        egressGuard.requireDeliveryAllowed("github.answer-request-comment");
        var write = new GraphQlWrite(egressGuard);
        var request = gitHub.ofWorkspace(workspaceId, connectionId)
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
