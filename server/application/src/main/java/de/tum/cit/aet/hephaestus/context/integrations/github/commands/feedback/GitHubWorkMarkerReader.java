package de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback;

import static de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerPages.body;
import static de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerPages.field;
import static de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerPages.graphField;
import static de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerPages.pages;
import static de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerPages.request;
import static de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerPages.string;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerReader;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubWorkMarkerReader implements WorkMarkerReader {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final String GITHUB_WORK = """
        query WorkDeliveryMarkerPage($owner: String!, $name: String!, $number: Int!, $after: String) {
            repository(owner: $owner, name: $name) {
                databaseId
                target: issueOrPullRequest(number: $number) {
                    __typename
                    %s
                }
            }
        }
        """;
    private static final String GITHUB_COMMENTS = """
        comments(first: 100, after: $after) {
            pageInfo { hasNextPage endCursor }
            nodes { id body viewerDidAuthor }
        }
        """;
    private static final String GITHUB_REVIEW_COMMENTS = """
        query WorkDeliveryMarkerThreadPage($thread: ID!, $after: String) {
            node(id: $thread) {
                ... on PullRequestReviewThread {
                    comments(first: 100, after: $after) {
                        pageInfo { hasNextPage endCursor }
                        nodes { id body state viewerDidAuthor }
                    }
                }
            }
        }
        """;

    private final GitHubCalls github;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public void read(long workspaceId, ActiveConnection connection, Target target, Consumer<NativePart> consume) {
        var path = target.repositoryPath().split("/", -1);
        long repositoryId = target.repositoryId();
        if (path.length != 2) throw new ReadFailure("no-binding");
        var client = github.afterRestore(workspaceId, connection.fencingToken()).graphQl(REQUEST_TIMEOUT);
        var variables = Map.<String, @Nullable Object>of("owner", path[0], "name", path[1], "number", target.number());
        String comments = GITHUB_WORK.formatted(
                "... on Issue {" + GITHUB_COMMENTS + "} ... on PullRequest {" + GITHUB_COMMENTS + "}");
        Map<?, ?> first = githubWork(client, comments, variables, null, repositoryId);
        Object type = first.get("__typename");
        if (!"Issue".equals(type) && !"PullRequest".equals(type)) throw new ReadFailure("incomplete-page");
        pages(
                after -> field(
                        after == null ? first : githubWork(client, comments, variables, after, repositoryId),
                        "comments"),
                "hasNextPage",
                "endCursor",
                comment -> addGitHub(comment, null, false, consume));
        if (!"PullRequest".equals(type)) return;
        String reviews = GITHUB_WORK.formatted("""
            ... on PullRequest {
                reviews(first: 100, after: $after) {
                    pageInfo { hasNextPage endCursor }
                    nodes { id body state viewerDidAuthor }
                }
            }
            """);
        pages(
                after -> field(githubWork(client, reviews, variables, after, repositoryId), "reviews"),
                "hasNextPage",
                "endCursor",
                review -> addGitHub(review, null, false, consume));
        String threads = GITHUB_WORK.formatted("""
            ... on PullRequest {
                reviewThreads(first: 100, after: $after) {
                    pageInfo { hasNextPage endCursor }
                    nodes { id subjectType }
                }
            }
            """);
        pages(
                after -> field(githubWork(client, threads, variables, after, repositoryId), "reviewThreads"),
                "hasNextPage",
                "endCursor",
                thread -> {
                    String threadRef = string(thread, "id");
                    boolean onLine = switch (string(thread, "subjectType")) {
                        case "LINE" -> true;
                        case "FILE" -> false;
                        default -> throw new ReadFailure("incomplete-page");
                    };
                    pages(
                            after -> graphField(
                                    request(
                                            client,
                                            GITHUB_REVIEW_COMMENTS,
                                            Map.<String, @Nullable Object>of("thread", threadRef),
                                            "after",
                                            after),
                                    "node.comments"),
                            "hasNextPage",
                            "endCursor",
                            comment -> addGitHub(comment, threadRef, onLine, consume));
                });
    }

    private static Map<?, ?> githubWork(
            GraphQlClient client,
            String document,
            Map<String, @Nullable Object> variables,
            @Nullable String after,
            long nativeId) {
        var root = graphField(request(client, document, variables, "after", after), "repository");
        if (!Long.toString(nativeId).equals(String.valueOf(root.get("databaseId"))))
            throw new ReadFailure("no-binding");
        return field(root, "target");
    }

    private static void addGitHub(
            Map<?, ?> node, @Nullable String threadRef, boolean onLine, Consumer<NativePart> consume) {
        Boolean own = node.get("viewerDidAuthor") instanceof Boolean flag ? flag : null;
        consume.accept(NativePart.fromProvider(
                string(node, "id"), threadRef, body(node), own, "PENDING".equals(node.get("state")), onLine));
    }
}
