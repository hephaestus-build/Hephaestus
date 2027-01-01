package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.WorkMarkerReader;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabWorkMarkerReaderTest {
    @Test
    void readsOlderIssueNotesAndRequiresKnownAuthorsAndViewer() {
        var connection = gitLab(1L, 41L, "https://gitlab.example.test");
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(client.document(anyString())).thenAnswer(call -> {
            assertThat(call.<String>getArgument(0)).contains("target: issue(iid: $iid)");
            return request;
        });
        when(request.variables(Map.<String, @Nullable Object>of("project", "group/project", "iid", "31")))
                .thenReturn(request);
        var foreign = note("gid://gitlab/Note/6", "gid://gitlab/User/18", "other author's body", null);
        foreign.remove("discussion");
        when(request.execute())
                .thenReturn(
                        Mono.just(gitLabNotesPage(Map.of("hasPreviousPage", true, "startCursor", "older"), List.of())))
                .thenReturn(Mono.just(gitLabNotesPage(
                        Map.of("hasPreviousPage", false),
                        List.of(foreign, note("gid://gitlab/Note/7", "gid://gitlab/User/17", "body", null)))))
                .thenReturn(Mono.just(gitLabNotesPage(
                        Map.of("hasPreviousPage", false),
                        List.of(unthreaded("gid://gitlab/Note/8", null, "ordinary note")))))
                .thenReturn(Mono.just(gitLabNotesPage(Map.of(), Map.of("hasPreviousPage", false), List.of())))
                .thenReturn(Mono.just(gitLabNotesPage(
                        Map.of("hasPreviousPage", false),
                        List.of(
                                unthreaded("gid://gitlab/Note/9", null, "<!-- hephaestus:v1 -->"),
                                unthreaded("gid://gitlab/Note/10", null, "<!-- hephaestus:v1 -->")))))
                .thenReturn(Mono.just(gitLabNotesPage(
                        Map.of("hasPreviousPage", false),
                        List.of(unthreaded("gid://gitlab/Note/11", "gid://gitlab/User/18", "<!-- hephaestus:v1 -->")))))
                .thenReturn(Mono.just(gitLabNotesPage(
                        Map.of(),
                        Map.of("hasPreviousPage", false),
                        List.of(unthreaded(
                                "gid://gitlab/Note/12", "gid://gitlab/User/17", "<!-- hephaestus:v1 -->")))));
        var graphQl = mock(GitLabCalls.Access.class);
        when(graphQl.graphQl(any())).thenReturn(client);
        var reader = new GitLabWorkMarkerReader(GitLabCallsFixture.withGraphQlOf(
                graphQl,
                GitLabCallsFixture.answeredBy(
                        mock(StoredCredentials.class), call -> Mono.error(new AssertionError("no REST request")))));
        var parts = new ArrayList<WorkMarkerReader.NativePart>();
        var target = new WorkMarkerReader.Target("group/project", 123L, 31, false);
        reader.read(9L, connection, target, parts::add);

        assertThat(parts)
                .containsExactly(
                        new WorkMarkerReader.NativePart(
                                "gid://gitlab/Note/6", null, "other author's body", false, false, false),
                        new WorkMarkerReader.NativePart(
                                "gid://gitlab/Note/7", "gid://gitlab/Discussion/1", "body", true, false, false));
        verify(request).variable("before", "older");
        verify(request, times(2)).execute();
        assertThatThrownBy(() -> reader.read(9L, connection, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("unknown-author");
        assertThatThrownBy(() -> reader.read(9L, connection, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("incomplete-page");
        assertThatThrownBy(() -> reader.read(9L, connection, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("author-unknown:gid://gitlab/Note/9");
        assertThatThrownBy(() -> reader.read(9L, connection, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("foreign-marker:gid://gitlab/Note/11");
        assertThatThrownBy(() -> reader.read(9L, connection, target, parts::add))
                .isInstanceOf(WorkMarkerReader.ReadFailure.class)
                .hasMessage("author-unknown:gid://gitlab/Note/12");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReportWhetherAMergeRequestNoteHasALinePosition(boolean onLine) {
        var connection = gitLab(1L, 41L, "https://gitlab.example.test");
        var graphQl = mock(GitLabCalls.Access.class);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(GraphQlClient.RequestSpec.class);
        when(graphQl.graphQl(any())).thenReturn(client);
        when(client.document(anyString())).thenAnswer(call -> {
            assertThat(call.<String>getArgument(0))
                    .contains("target: mergeRequest(iid: $iid)", "position { oldLine newLine }");
            return request;
        });
        when(request.variables(Map.<String, @Nullable Object>of("project", "group/project", "iid", "31")))
                .thenReturn(request);
        var position = new HashMap<String, @Nullable Object>();
        position.put("oldLine", 12);
        position.put("newLine", null);
        var note = note("gid://gitlab/Note/7", "gid://gitlab/User/17", "body", onLine ? position : null);
        when(request.execute()).thenReturn(Mono.just(gitLabNotesPage(Map.of("hasPreviousPage", false), List.of(note))));
        var asked = new ArrayList<String>();
        var credentials = new ConnectedWorkspaces();
        credentials.connect(9L, new Row(connection, new BearerToken("synthetic-token", null)));
        var reader = new GitLabWorkMarkerReader(GitLabCallsFixture.withGraphQlOf(
                graphQl, GitLabCallsFixture.answeredBy(credentials, call -> {
                    asked.add(call.url() + " " + call.headers().getFirst(HttpHeaders.AUTHORIZATION));
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header("Content-Type", "application/json")
                            .body("[]")
                            .build());
                })));
        var parts = new ArrayList<WorkMarkerReader.NativePart>();

        reader.read(9L, connection, new WorkMarkerReader.Target("group/project", 123L, 31, true), parts::add);

        assertThat(parts)
                .containsExactly(new WorkMarkerReader.NativePart(
                        "gid://gitlab/Note/7", "gid://gitlab/Discussion/1", "body", true, false, onLine));
        assertThat(asked)
                .containsExactly("https://gitlab.example.test/api/v4/projects/123/merge_requests/31/draft_notes"
                        + " Bearer synthetic-token");
    }

    private static Map<String, @Nullable Object> note(
            String id, String author, String body, @Nullable Map<String, ?> position) {
        var note = new HashMap<String, @Nullable Object>();
        note.put("id", id);
        note.put("author", Map.of("id", author));
        note.put("body", body);
        note.put("discussion", Map.of("id", "gid://gitlab/Discussion/1"));
        note.put("position", position);
        return note;
    }

    /** A note outside any discussion and off the diff, with no author when {@code author} is null. */
    private static Map<String, @Nullable Object> unthreaded(String id, @Nullable String author, String body) {
        var note = new HashMap<String, @Nullable Object>();
        note.put("id", id);
        if (author != null) note.put("author", Map.of("id", author));
        note.put("body", body);
        note.put("position", null);
        return note;
    }

    private static ClientGraphQlResponse gitLabNotesPage(Map<String, ?> pageInfo, List<Map<String, ?>> nodes) {
        return gitLabNotesPage(Map.of("id", "gid://gitlab/User/17"), pageInfo, nodes);
    }

    private static ClientGraphQlResponse gitLabNotesPage(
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
