package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** A stored label goes only when GitLab lists the labels of the project itself, up to the last page. */
class GitLabLabelSyncServiceTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;

    @Mock
    private GitLabGraphQlClientProvider clients;

    @Mock
    private GitLabLabelProcessor processor;

    @Mock
    private GitLabProjectAdmission admission;

    private Project repository;
    private GitLabProjectAdmission.ProjectRead start;
    private GitLabLabelSyncService service;

    @BeforeEach
    void setUp() {
        repository = new Project();
        repository.setId(7L);
        repository.setNativeId(4001L);
        repository.setPathWithNamespace("acme/widgets");
        repository.setServerId(77L);
        start = GitLabAdmissionTestFixtures.permit(admission, WORKSPACE_ID, repository, 3L);
        lenient().when(clients.getRateLimitRemaining(WORKSPACE_ID)).thenReturn(100);
        service = new GitLabLabelSyncService(
                new GitLabListReader(
                        clients,
                        new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                        new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO)),
                processor,
                admission);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // GitLab shows no project on this path.
                "null",
                // Another project has the path now.
                "{\"id\":\"gid://gitlab/Project/4002\",\"labels\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false}}}",
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":null}",
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[]}}",
                "{\"labels\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false}}}",
                // More pages follow a page without entries.
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"next\"}}}",
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[null],\"pageInfo\":{\"hasNextPage\":false}}}",
                // The label has no name.
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[{\"id\":\"gid://gitlab/ProjectLabel/1\"}],\"pageInfo\":{\"hasNextPage\":false}}}",
            })
    void shouldKeepTheStoredLabelsWhenTheAnswerIsNotAWholePageOfTheProject(String project) {
        answer(project);

        var result = service.syncLabels(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).removeUnlisted(any(), any(), any());
    }

    @Test
    void shouldKeepTheStoredLabelsWhenGitLabCouldNotReadAFieldOfThePage() {
        answerWith("{\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[],"
                + "\"pageInfo\":{\"hasNextPage\":false}}}},\"errors\":[{\"message\":\"Internal server error\","
                + "\"path\":[\"project\",\"labels\",\"nodes\",0]}]}");

        var result = service.syncLabels(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).removeUnlisted(any(), any(), any());
    }

    @Test
    void shouldRemoveTheStoredLabelsWhenTheProjectHasNone() {
        answer("{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false}}}");

        var result = service.syncLabels(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isTrue();
        verify(processor).removeUnlisted(repository, Set.of(), start);
    }

    @Test
    void shouldKeepTheStoredLabelsWhenTheListNeverEnds() {
        var pages = IntStream.iterate(1, page -> page + 1)
                .mapToObj(page ->
                        "{\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[{\"id\":\"gid://gitlab/ProjectLabel/3\",\"title\":\"l"
                                + page + "\"}],\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"c" + page + "\"}}}}}")
                .iterator();
        answerWith(pages);

        var result = service.syncLabels(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).removeUnlisted(any(), any(), any());
    }

    /** A page is worth what authorized it. That a label is gone is worth what authorized the whole list. */
    @Test
    void shouldStoreEachPageWithItsOwnGrantAndRemoveWithTheFirst() {
        var renewed = new GitLabProjectAdmission.ProjectRead(
                start.connection(), start.repositoryId(), start.nativeId(), start.monitorId() + 1);
        when(admission.renewed(start)).thenReturn(start, renewed);
        answer(
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[{\"id\":\"gid://gitlab/ProjectLabel/1\",\"title\":\"first\"}],"
                        + "\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"next\"}}}",
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[{\"id\":\"gid://gitlab/ProjectLabel/2\",\"title\":\"second\"}],"
                        + "\"pageInfo\":{\"hasNextPage\":false}}}");

        service.syncLabels(WORKSPACE_ID, repository);

        verify(processor).process(argThat(label -> label.title().equals("first")), any(), eq(start));
        verify(processor).process(argThat(label -> label.title().equals("second")), any(), eq(renewed));
        verify(processor).removeUnlisted(repository, Set.of(1L, 2L), start);
    }

    private void answer(String... projects) {
        answerWith(Stream.of(projects)
                .map(project -> "{\"data\":{\"project\":" + project + "}}")
                .toArray(String[]::new));
    }

    private void answerWith(String... bodies) {
        answerWith(List.of(bodies).iterator());
    }

    private void answerWith(Iterator<String> pages) {
        when(clients.forScope(eq(WORKSPACE_ID), any()))
                .thenReturn(HttpGraphQlClient.builder(WebClient.builder()
                                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                        .body(pages.next())
                                        .build())))
                        .url("https://gitlab.example/api/graphql")
                        .documentSource(new FragmentMergingDocumentSource(
                                List.of(
                                        new ClassPathResource("graphql/gitlab/operations/"),
                                        new ClassPathResource("graphql/gitlab/fragments/")),
                                List.of(".graphql", ".gql"),
                                List.of(new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql"))))
                        .build());
    }
}
