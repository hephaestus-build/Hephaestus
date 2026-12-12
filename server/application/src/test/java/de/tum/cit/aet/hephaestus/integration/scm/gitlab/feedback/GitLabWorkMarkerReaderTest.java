package de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebClients;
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
class GitLabWorkMarkerReaderTest {
    @Test
    void readsOlderIssueNotesAndRequiresKnownAuthorsAndViewer() {
        var credential = mock(ActiveScm.class);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(client.document(anyString())).thenAnswer(call -> {
            assertThat(call.<String>getArgument(0)).contains("target: issue(iid: $iid)");
            return request;
        });
        when(request.variables(Map.<String, @Nullable Object>of("project", "group/project", "iid", "31")))
                .thenReturn(request);
        when(request.execute())
                .thenReturn(
                        Mono.just(gitLabIssuePage(Map.of("hasPreviousPage", true, "startCursor", "older"), List.of())))
                .thenReturn(Mono.just(gitLabIssuePage(
                        Map.of("hasPreviousPage", false),
                        List.of(
                                Map.of(
                                        "id", "gid://gitlab/Note/6",
                                        "author", Map.of("id", "gid://gitlab/User/18"),
                                        "body", "other author's body"),
                                Map.of(
                                        "id",
                                        "gid://gitlab/Note/7",
                                        "author",
                                        Map.of("id", "gid://gitlab/User/17"),
                                        "discussion",
                                        Map.of("id", "gid://gitlab/Discussion/1"),
                                        "body",
                                        "body")))))
                .thenReturn(Mono.just(gitLabIssuePage(
                        Map.of("hasPreviousPage", false),
                        List.of(Map.of("id", "gid://gitlab/Note/8", "body", "ordinary note")))))
                .thenReturn(Mono.just(gitLabIssuePage(Map.of(), Map.of("hasPreviousPage", false), List.of())));
        var gitlab = mock(GitLabGraphQlClientProvider.class);
        when(gitlab.forRestoreRead(credential)).thenReturn(client);
        var reader = new GitLabWorkMarkerReader(gitlab, mock(GitLabWebClients.class));
        var parts = new ArrayList<WorkMarkerReader.NativePart>();
        var target = new WorkMarkerReader.Target("group/project", 123L, 31, false);
        reader.read(credential, target, parts::add);

        assertThat(parts)
                .containsExactly(
                        new WorkMarkerReader.NativePart(
                                "gid://gitlab/Note/6", null, "other author's body", false, false),
                        new WorkMarkerReader.NativePart(
                                "gid://gitlab/Note/7", "gid://gitlab/Discussion/1", "body", true, false));
        verify(request).variable("before", "older");
        verify(request, times(2)).execute();
        assertThatThrownBy(() -> reader.read(credential, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("incomplete-page");
        assertThatThrownBy(() -> reader.read(credential, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("incomplete-page");
    }

    private static ClientGraphQlResponse gitLabIssuePage(Map<String, ?> pageInfo, List<Map<String, ?>> nodes) {
        return gitLabIssuePage(Map.of("id", "gid://gitlab/User/17"), pageInfo, nodes);
    }

    private static ClientGraphQlResponse gitLabIssuePage(
            Map<String, ?> viewer, Map<String, ?> pageInfo, List<Map<String, ?>> nodes) {
        return GraphQlResponses.of(
                Map.of(
                        "currentUser",
                        viewer,
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/123",
                                "target",
                                Map.of("notes", Map.of("pageInfo", pageInfo, "nodes", nodes)))),
                List.of());
    }
}
