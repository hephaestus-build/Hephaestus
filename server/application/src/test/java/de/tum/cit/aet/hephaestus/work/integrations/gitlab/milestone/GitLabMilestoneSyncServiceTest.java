package de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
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
    private static final long STORED_ID = 9L;

    @Mock
    private GitLabGraphQlClientProvider clients;

    @Mock
    private GitLabMilestoneProcessor processor;

    @Mock
    private MilestoneRepository milestones;

    @Mock
    private GitLabProjectAdmission admission;

    @Mock
    private GitLabOrganizationLinkService organizationLinkService;

    private Repository repository;
    private GitLabMilestoneSyncService service;

    @BeforeEach
    void setUp() {
        repository = new Repository();
        repository.setId(7L);
        repository.setNativeId(4001L);
        repository.setNameWithOwner("acme/widgets");
        repository.setProviderId(77L);
        GitLabAdmissionTestFixtures.permit(admission, WORKSPACE_ID, repository, 3L);
        lenient().when(clients.getRateLimitRemaining(WORKSPACE_ID)).thenReturn(100);
        var stored = new Milestone();
        stored.setId(STORED_ID);
        stored.setNumber(1);
        lenient().when(milestones.findAllByRepository_Id(7L)).thenReturn(List.of(stored));
        service = new GitLabMilestoneSyncService(
                new GitLabListReader(
                        clients,
                        new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                        new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO)),
                processor,
                milestones,
                admission,
                organizationLinkService);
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

        var result = service.syncMilestonesForRepository(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).delete(anyLong(), any());
    }

    @Test
    void shouldKeepTheStoredMilestonesWhenGitLabCouldNotReadAFieldOfThePage() {
        answerWith("{\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":{\"nodes\":[],"
                + "\"pageInfo\":{\"hasNextPage\":false}}}},\"errors\":[{\"message\":\"Internal server error\","
                + "\"path\":[\"project\",\"milestones\",\"nodes\",0]}]}");

        var result = service.syncMilestonesForRepository(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isFalse();
        verify(processor, never()).delete(anyLong(), any());
    }

    @Test
    void shouldRemoveTheStoredMilestonesWhenTheProjectHasNone() {
        answer(
                "{\"id\":\"gid://gitlab/Project/4001\",\"milestones\":{\"nodes\":[],\"pageInfo\":{\"hasNextPage\":false}}}");

        var result = service.syncMilestonesForRepository(WORKSPACE_ID, repository);

        assertThat(result.isCompleted()).isTrue();
        verify(processor).delete(eq(STORED_ID), any());
    }

    @ParameterizedTest
    @CsvSource({"501,true", "502,false"})
    void shouldStoreTheMilestonesOfTheConnectedGroupOnly(long listedGroupId, boolean stored) {
        when(organizationLinkService.connectedGroupId(WORKSPACE_ID)).thenReturn(Optional.of(501L));
        answerWith("""
                {"data":{"group":{"id":"gid://gitlab/Group/%d","milestones":{
                    "nodes":[{"id":"gid://gitlab/Milestone/31","iid":"3","title":"M","state":"active","groupMilestone":true}],
                    "pageInfo":{"hasNextPage":false}}}}}""".formatted(listedGroupId));

        var result = service.syncMilestonesForGroup(WORKSPACE_ID, "acme", List.of(repository));

        assertThat(result.isCompleted()).isEqualTo(stored);
        verify(processor, times(stored ? 1 : 0)).process(any(), any(), any());
        verify(processor, never()).delete(anyLong(), any());
    }

    @Test
    void shouldLeaveTheMilestonesOfTheGroupsProjectsToTheProjects() {
        when(organizationLinkService.connectedGroupId(WORKSPACE_ID)).thenReturn(Optional.of(501L));
        answerWith("""
                {"data":{"group":{"id":"gid://gitlab/Group/501","milestones":{
                    "nodes":[{"id":"gid://gitlab/Milestone/31","iid":"3","title":"M","state":"active","groupMilestone":false},
                             {"id":"gid://gitlab/Milestone/32","iid":"3","title":"G","state":"active","groupMilestone":true}],
                    "pageInfo":{"hasNextPage":false}}}}}""");

        service.syncMilestonesForGroup(WORKSPACE_ID, "acme", List.of(repository));

        var stored = ArgumentCaptor.forClass(GitLabMilestoneDTO.class);
        verify(processor, atLeastOnce()).process(stored.capture(), any(), any());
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
