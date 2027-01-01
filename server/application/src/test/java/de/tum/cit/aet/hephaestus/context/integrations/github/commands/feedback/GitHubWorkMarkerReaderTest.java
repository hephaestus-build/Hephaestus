package de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerReader;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitHubWorkMarkerReaderTest {

    @Test
    void readsAllIssueCommentPagesAndUsesTheProvidersAuthorFlag() {
        var connection = gitHubApp(1L, 1L);
        var github = mock(GitHubCalls.class);
        var access = mock(GitHubCalls.Access.class);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(github.afterRestore(9L, connection.fencingToken())).thenReturn(access);
        when(access.graphQl(any())).thenReturn(client);
        when(client.document(anyString())).thenReturn(request);
        when(request.variables(Map.<String, @Nullable Object>of("owner", "group", "name", "project", "number", 31)))
                .thenReturn(request);
        when(request.execute())
                .thenReturn(Mono.just(issuePage(
                        Map.of("hasNextPage", true, "endCursor", "next"),
                        Map.of("id", "comment-1", "body", "foreign", "viewerDidAuthor", false))))
                .thenReturn(Mono.just(issuePage(
                        Map.of("hasNextPage", false),
                        Map.of("id", "comment-2", "body", "own", "viewerDidAuthor", true))))
                .thenReturn(Mono.just(
                        issuePage(Map.of("hasNextPage", false), Map.of("id", "comment-3", "body", "ordinary comment"))))
                .thenReturn(Mono.just(issuePage(
                        Map.of("hasNextPage", false), Map.of("id", "comment-4", "body", "<!-- hephaestus:v1 -->"))))
                .thenReturn(Mono.just(issuePage(
                        Map.of("hasNextPage", false),
                        Map.of("id", "comment-5", "body", "<!-- hephaestus:v1 -->", "viewerDidAuthor", false))));

        var parts = new ArrayList<WorkMarkerReader.NativePart>();
        var reader = new GitHubWorkMarkerReader(github);
        var target = new WorkMarkerReader.Target("group/project", 123L, 31, false);
        reader.read(9L, connection, target, parts::add);

        assertThat(parts)
                .containsExactly(
                        new WorkMarkerReader.NativePart("comment-1", null, "foreign", false, false, false),
                        new WorkMarkerReader.NativePart("comment-2", null, "own", true, false, false));
        verify(request).variable("after", "next");
        assertThatThrownBy(() -> reader.read(9L, connection, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("unknown-author");
        assertThatThrownBy(() -> reader.read(9L, connection, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("author-unknown:comment-4");
        assertThatThrownBy(() -> reader.read(9L, connection, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("foreign-marker:comment-5");
    }

    @Test
    void shouldReportWhichReviewCommentsAreOnALine() {
        var connection = gitHubApp(1L, 1L);
        var github = mock(GitHubCalls.class);
        var access = mock(GitHubCalls.Access.class);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class, RETURNS_SELF);
        when(github.afterRestore(9L, connection.fencingToken())).thenReturn(access);
        when(access.graphQl(any())).thenReturn(client);
        when(client.document(anyString())).thenReturn(request);
        when(request.execute())
                .thenReturn(pullRequestPage("comments", List.of()))
                .thenReturn(pullRequestPage(
                        "reviews", List.of(Map.of("id", "review", "body", "review body", "viewerDidAuthor", true))))
                .thenReturn(pullRequestPage(
                        "reviewThreads",
                        List.of(
                                Map.of("id", "line-thread", "subjectType", "LINE"),
                                Map.of("id", "file-thread", "subjectType", "FILE"))))
                .thenReturn(threadPage("line-comment"))
                .thenReturn(threadPage("file-comment"));
        var parts = new ArrayList<WorkMarkerReader.NativePart>();

        new GitHubWorkMarkerReader(github)
                .read(9L, connection, new WorkMarkerReader.Target("group/project", 123L, 31, false), parts::add);

        assertThat(parts)
                .containsExactly(
                        new WorkMarkerReader.NativePart("review", null, "review body", true, false, false),
                        new WorkMarkerReader.NativePart("line-comment", "line-thread", "body", true, false, true),
                        new WorkMarkerReader.NativePart("file-comment", "file-thread", "body", true, false, false));
    }

    private static Mono<ClientGraphQlResponse> pullRequestPage(String field, List<Map<String, ?>> nodes) {
        return Mono.just(GraphQlResponses.of(
                Map.of(
                        "repository",
                        Map.of(
                                "databaseId",
                                123,
                                "target",
                                Map.of(
                                        "__typename",
                                        "PullRequest",
                                        field,
                                        Map.of("nodes", nodes, "pageInfo", Map.of("hasNextPage", false))))),
                List.of()));
    }

    private static Mono<ClientGraphQlResponse> threadPage(String comment) {
        return Mono.just(GraphQlResponses.of(
                Map.of(
                        "node",
                        Map.of(
                                "comments",
                                Map.of(
                                        "nodes",
                                                List.of(Map.of("id", comment, "body", "body", "viewerDidAuthor", true)),
                                        "pageInfo", Map.of("hasNextPage", false)))),
                List.of()));
    }

    private static ClientGraphQlResponse issuePage(Map<String, ?> pageInfo, Map<String, ?> note) {
        return GraphQlResponses.of(
                Map.of(
                        "repository",
                        Map.of(
                                "databaseId",
                                123,
                                "target",
                                Map.of(
                                        "__typename",
                                        "Issue",
                                        "comments",
                                        Map.of("nodes", List.of(note), "pageInfo", pageInfo)))),
                List.of());
    }
}
