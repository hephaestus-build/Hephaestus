package de.tum.cit.aet.hephaestus.work.scm.gitlab.label;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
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
    private static final long STORED_ID = 9L;

    @Mock
    private GitLabGraphQlClientProvider clients;

    @Mock
    private GitLabLabelProcessor processor;

    @Mock
    private LabelRepository labels;

    @Mock
    private GitLabProjectAdmission admission;

    private Repository repository;
    private GitLabProjectAdmission.ProjectRead start;
    private GitLabLabelSyncService service;

    @BeforeEach
    void setUp() {
        repository = new Repository();
        repository.setId(7L);
        repository.setNativeId(4001L);
        repository.setNameWithOwner("acme/widgets");
        repository.setProviderId(77L);
        start = GitLabAdmissionTestFixtures.permit(admission, WORKSPACE_ID, repository, 3L);
        lenient().when(clients.getRateLimitRemaining(WORKSPACE_ID)).thenReturn(100);
        lenient().when(processor.delete(anyLong(), any(), any())).thenReturn(true);
        var stored = new Label();
        stored.setId(STORED_ID);
        stored.setName("bug");
        lenient().when(labels.findAllByRepository_Id(7L)).thenReturn(List.of(stored));
        service = new GitLabLabelSyncService(
                clients,
                new GitLabGraphQlResponseHandler(new GitLabExceptionClassifier(new SimpleMeterRegistry())),
                processor,
                labels,
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO),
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
            })
    void shouldKeepTheStoredLabelsWhenTheAnswerIsNotAWholePageOfTheProject(String project) {
        answer(project);

        var result = service.syncLabelsForRepository(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).delete(anyLong(), any(), any());
    }

    @Test
    void shouldKeepTheStoredLabelsWhenGitLabCouldNotReadAFieldOfThePage() {
        answerWith("{\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[],"
                + "\"pageInfo\":{\"hasNextPage\":false}}}},\"errors\":[{\"message\":\"Internal server error\","
                + "\"path\":[\"project\",\"labels\",\"nodes\",0]}]}");

        var result = service.syncLabelsForRepository(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).delete(anyLong(), any(), any());
    }

    @Test
    void shouldRemoveTheStoredLabelsWhenTheProjectHasNone() {
        answer("{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false}}}");

        var result = service.syncLabelsForRepository(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isTrue();
        verify(processor).delete(eq(STORED_ID), any(), any());
    }

    /** A page is worth what authorized it. That a label is gone is worth what authorized the whole list. */
    @Test
    void shouldStoreEachPageWithItsOwnGrantAndRemoveWithTheFirst() {
        var renewed = new GitLabProjectAdmission.ProjectRead(
                start.connection(), start.repositoryId(), start.nativeId(), start.monitorId() + 1);
        when(admission.renewed(start)).thenReturn(start, renewed);
        answer(
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[{\"title\":\"first\"}],"
                        + "\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"next\"}}}",
                "{\"id\":\"gid://gitlab/Project/4001\",\"labels\":{\"nodes\":[{\"title\":\"second\"}],"
                        + "\"pageInfo\":{\"hasNextPage\":false}}}");

        service.syncLabelsForRepository(WORKSPACE_ID, repository);

        verify(processor).process(argThat(label -> label.title().equals("first")), any(), any(), eq(start));
        verify(processor).process(argThat(label -> label.title().equals("second")), any(), any(), eq(renewed));
        verify(processor).delete(eq(STORED_ID), any(), eq(start));
    }

    private void answer(String... projects) {
        answerWith(Stream.of(projects)
                .map(project -> "{\"data\":{\"project\":" + project + "}}")
                .toArray(String[]::new));
    }

    private void answerWith(String... bodies) {
        var pages = List.of(bodies).iterator();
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
