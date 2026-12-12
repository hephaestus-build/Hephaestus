package de.tum.cit.aet.hephaestus.integration.scm.github.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerReader;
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
        var credential = mock(ActiveScm.class);
        var github = mock(GitHubGraphQlClientProvider.class);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(github.forRestoreRead(credential)).thenReturn(client);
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
                .thenReturn(Mono.just(issuePage(
                        Map.of("hasNextPage", false), Map.of("id", "comment-3", "body", "ordinary comment"))));

        var parts = new ArrayList<WorkMarkerReader.NativePart>();
        var reader = new GitHubWorkMarkerReader(github);
        var target = new WorkMarkerReader.Target("group/project", 123L, 31, false);
        reader.read(credential, target, parts::add);

        assertThat(parts)
                .containsExactly(
                        new WorkMarkerReader.NativePart("comment-1", null, "foreign", false, false),
                        new WorkMarkerReader.NativePart("comment-2", null, "own", true, false));
        verify(request).variable("after", "next");
        assertThatThrownBy(() -> reader.read(credential, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("unknown-author");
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
