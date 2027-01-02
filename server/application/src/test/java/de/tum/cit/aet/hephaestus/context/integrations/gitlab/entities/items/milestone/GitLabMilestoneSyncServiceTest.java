package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** A stored milestone goes only when GitLab lists the milestones of the project itself, up to the last page. */
class GitLabMilestoneSyncServiceTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;

    @Mock
    private GitLabGraphQlClientProvider clients;

    @Mock
    private GitLabMilestoneProcessor processor;

    @Mock
    private GitLabProjectAdmission admission;

    @Mock
    private ActiveConnections connections;

    @Mock
    private RepositorySources sources;

    private Project repository;
    private GitLabMilestoneSyncService service;

    @BeforeEach
    void setUp() {
        repository = new Project();
        repository.setId(7L);
        repository.setNativeId(4001L);
        repository.setPathWithNamespace("acme/widgets");
        repository.setServerId(77L);
        GitLabAdmissionTestFixtures.permit(admission, WORKSPACE_ID, repository, 3L);
        lenient().when(clients.getRateLimitRemaining(WORKSPACE_ID)).thenReturn(100);
        service = new GitLabMilestoneSyncService(
                new GitLabListReader(
                        clients,
                        new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                        new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO)),
                processor,
                admission,
                connections,
                sources);
    }

    private void connectGroup() {
        when(connections.findActive(WORKSPACE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(ActiveConnectionFixtures.gitLab(1L, 501L, "https://gitlab.example")));
        when(sources.serverId(WORKSPACE_ID, IntegrationKind.GITLAB.path())).thenReturn(Optional.of(77L));
        GitLabAdmissionTestFixtures.connection(admission, WORKSPACE_ID, 77L, "acme");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // GitLab shows no project on this path.
                "null",
                // Another project has the path now.
                "{\"id\":\"gid://gitlab/Project/4002\",\"milestones\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false}}}",
                "{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":null}",
                "{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":{\"nodes\":[]}}",
                "{\"milestones\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false}}}",
                // More pages follow a page without entries.
                "{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":true,\"endCursor\":\"next\"}}}",
                "{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":{\"nodes\":[null],\"pageInfo\":{\"hasNextPage\":false}}}",
                // The milestone has no title.
                "{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":{\"nodes\":[{\"id\":\"gid://gitlab/Milestone/31\",\"iid\":\"1\"}],\"pageInfo\":{\"hasNextPage\":false}}}",
            })
    void shouldKeepTheStoredMilestonesWhenTheAnswerIsNotAWholePageOfTheProject(String project) {
        answer(project);

        var result = service.syncMilestones(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).removeUnlisted(anyLong(), any());
    }

    @Test
    void shouldKeepTheStoredMilestonesWhenGitLabCouldNotReadAFieldOfThePage() {
        answerWith("{\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":{\"nodes\":[],"
                + "\"pageInfo\":{\"hasNextPage\":false}}}},\"errors\":[{\"message\":\"Internal server error\","
                + "\"path\":[\"project\",\"milestones\",\"nodes\",0]}]}");

        var result = service.syncMilestones(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).removeUnlisted(anyLong(), any());
    }

    @Test
    void shouldRemoveTheStoredMilestonesWhenTheProjectHasNone() {
        answer(
                "{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false}}}");

        var result = service.syncMilestones(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isTrue();
        verify(processor).removeUnlisted(7L, Set.of());
    }

    @ParameterizedTest
    @CsvSource({"501,true", "502,false"})
    void shouldStoreTheMilestonesOfTheConnectedGroupOnly(long listedGroupId, boolean stored) {
        connectGroup();
        answerWith("""
                {"data":{"group":{"id":"gid://gitlab/Group/%d","milestones":{
                    "nodes":[{"id":"gid://gitlab/Milestone/31","iid":"3","title":"M","state":"active","groupMilestone":true}],
                    "pageInfo":{"hasNextPage":false}}}}}""".formatted(listedGroupId));

        var result = service.syncGroupMilestones(WORKSPACE_ID);

        assertThat(result.isCompleted()).isEqualTo(stored);
        verify(processor, times(stored ? 1 : 0)).process(any(), eq(77L), isNull(), any());
        verify(processor, never()).removeUnlisted(anyLong(), any());
    }

    @Test
    void shouldLeaveTheMilestonesOfTheGroupsProjectsToTheProjects() {
        connectGroup();
        answerWith("""
                {"data":{"group":{"id":"gid://gitlab/Group/501","milestones":{
                    "nodes":[{"id":"gid://gitlab/Milestone/31","iid":"3","title":"M","state":"active","groupMilestone":false},
                             {"id":"gid://gitlab/Milestone/32","iid":"3","title":"G","state":"active","groupMilestone":true}],
                    "pageInfo":{"hasNextPage":false}}}}}""");

        service.syncGroupMilestones(WORKSPACE_ID);

        var stored = ArgumentCaptor.forClass(GitLabMilestoneDTO.class);
        verify(processor, atLeastOnce()).process(stored.capture(), eq(77L), isNull(), any());
        assertThat(stored.getAllValues())
                .extracting(GitLabMilestoneDTO::nativeId)
                .containsExactly(32L);
    }

    private void answer(String project) {
        answerWith("{\"data\":{\"project\":" + project + "}}");
    }

    private void answerWith(String body) {
        when(clients.forScope(eq(WORKSPACE_ID), any()))
                .thenReturn(HttpGraphQlClient.builder(WebClient.builder()
                                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                        .body(body)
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
