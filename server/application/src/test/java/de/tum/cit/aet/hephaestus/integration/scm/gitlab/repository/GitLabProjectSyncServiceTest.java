package de.tum.cit.aet.hephaestus.integration.scm.gitlab.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.integration.core.spi.RepositoryReadersProvider.Credential;
import de.tum.cit.aet.hephaestus.integration.core.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.integration.core.spi.RepositoryReadersProvider.RepositoryReads;
import de.tum.cit.aet.hephaestus.integration.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryObservationStore.Result;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabExceptionClassifier;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebClients;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.organization.GitLabGroupProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabProjectSyncServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final Long TEST_PROVIDER_ID = 100L;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    @Mock
    private GitLabProjectProcessor projectProcessor;

    @Mock
    private GitLabGroupProcessor groupProcessor;

    @Mock
    private SourceProviderNamespaces providerNamespaces;

    @Mock
    private RepositoryObservationStore observations;

    private final GitLabProperties gitLabProperties = new GitLabProperties(
            "https://gitlab.com",
            Duration.ofSeconds(30),
            Duration.ofSeconds(60),
            Duration.ofMillis(10),
            Duration.ofMinutes(5));

    private GitLabProjectSyncService service;
    private GitLabProjectAdmission.ConnectionRead originalConnection;

    @BeforeEach
    void setUp() {
        originalConnection = GitLabAdmissionTestFixtures.connection(projectAdmission, 1L, TEST_PROVIDER_ID, "my-org");
        IdentityProvider gitLabProvider = TestEntities.gitProvider(TEST_PROVIDER_ID, IdentityProviderType.GITLAB);
        gitLabProvider.setServerUrl(gitLabProperties.defaultServerUrl());
        lenient()
                .when(providerNamespaces.findForMirror(IdentityProviderType.GITLAB, "https://gitlab.com"))
                .thenReturn(Optional.of(gitLabProvider));

        // Default: responseHandler.handle() returns CONTINUE (valid response)
        lenient()
                .when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));

        service = newService(WebClient::builder);
    }

    private GitLabProjectSyncService newService(GitLabWebClients clients) {
        return newService(gitLabProperties, clients);
    }

    private GitLabProjectSyncService newService(GitLabProperties properties, GitLabWebClients clients) {
        return new GitLabProjectSyncService(
                graphQlClientProvider,
                responseHandler,
                projectProcessor,
                groupProcessor,
                properties,
                providerNamespaces,
                new GitLabExceptionClassifier(new SimpleMeterRegistry()),
                projectAdmission,
                clients,
                observations);
    }

    @ParameterizedTest
    @CsvSource({
        "OK, Public project, false",
        "NOT_FOUND, 404 Project Not Found, true",
        "NOT_FOUND, Gateway route missing, false",
        "FORBIDDEN, API access required, false",
        "UNAUTHORIZED, Access denied, false"
    })
    void shouldOnlyAcceptAProjectSpecificPublicMiss(HttpStatus status, String message, boolean missing) {
        assertThat(publicProjectResponse(status, message).isPublicProjectMissing(42L))
                .isEqualTo(missing);
    }

    @Test
    void shouldLeavePublicProjectRateLimitingOnTheRetryPath() {
        assertThatThrownBy(() -> publicProjectResponse(HttpStatus.TOO_MANY_REQUESTS, "Try later")
                        .isPublicProjectMissing(42L))
                .isInstanceOf(WebClientResponseException.TooManyRequests.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://gitlab.example.test/gitlab", "https://gitlab.example.test/gitlab/"})
    void shouldAskThePublicProjectUnderTheConfiguredPath(String serverUrl) {
        var asked = new ArrayList<String>();
        var underPath = new GitLabProperties(
                serverUrl,
                Duration.ofSeconds(30),
                Duration.ofSeconds(60),
                Duration.ofMillis(10),
                Duration.ofMinutes(5));

        newService(
                        underPath,
                        () -> WebClient.builder().exchangeFunction(request -> {
                            asked.add(request.url().toString());
                            return Mono.just(
                                    ClientResponse.create(HttpStatus.OK).build());
                        }))
                .isPublicProjectMissing(42L);

        assertThat(asked).containsExactly("https://gitlab.example.test/gitlab/api/v4/projects/42");
    }

    private GitLabProjectSyncService publicProjectResponse(HttpStatus status, String message) {
        return newService(() -> WebClient.builder().exchangeFunction(request -> {
            assertThat(request.url()).hasToString(gitLabProperties.defaultServerUrl() + "/api/v4/projects/42");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isNull();
            assertThat(request.headers().getFirst("PRIVATE-TOKEN")).isNull();
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{\"message\":\"" + message + "\"}")
                    .build());
        }));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecheckPublicLossWithTheCurrentMonitorAndCredential(boolean rotated) {
        var read = new GitLabProjectAdmission.ProjectRead(originalConnection, 11L, 42L, 7L);
        var credential = new Credential(originalConnection.connectionId(), 1L, 1L);
        var current = rotated ? new Credential(originalConnection.connectionId(), 2L, 1L) : credential;
        var before = new ReadersRead(1L, 7L, 42L, TEST_PROVIDER_ID, 1L, Instant.EPOCH, credential);
        var after = new ReadersRead(1L, 7L, 42L, TEST_PROVIDER_ID, 2L, Instant.EPOCH, current);
        when(providerNamespaces.isMirrorProvider(
                        TEST_PROVIDER_ID, IdentityProviderType.GITLAB, gitLabProperties.defaultServerUrl()))
                .thenReturn(true);
        when(observations.isPublic(11L)).thenReturn(true);
        when(observations.databaseTime()).thenReturn(Instant.EPOCH);
        when(projectAdmission.beginRepositoryReads(originalConnection))
                .thenReturn(new RepositoryReads(1L, TEST_PROVIDER_ID, Instant.EPOCH, Map.of(42L, after), current));
        doAnswer(invocation -> {
                    invocation.<Runnable>getArgument(1).run();
                    return true;
                })
                .when(projectAdmission)
                .runWrite(eq(read), any());

        publicProjectResponse(HttpStatus.NOT_FOUND, "404 Project Not Found").recheckPublicAccess(read, before);

        if (rotated) verify(observations, never()).restrictPublicAccess(anyLong(), anyLong(), any());
        else verify(observations).restrictPublicAccess(TEST_PROVIDER_ID, 11L, Instant.EPOCH);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404, 429})
    void shouldDistinguishRepositoryAccessLossFromRateLimits(int status) {
        var webClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                        .body("unavailable")
                        .build()))
                .build();
        when(graphQlClientProvider.forScope(1L))
                .thenReturn(HttpGraphQlClient.builder(webClient)
                        .documentSource(name -> Mono.just("query { project(fullPath: \"course/project\") { id } }"))
                        .build());
        assertThatThrownBy(() -> service.fetchProject(1L, "course/project"))
                .isInstanceOf(
                        status == 429
                                ? GraphQlTransportException.class
                                : RepositoryNotFoundOnGitProviderException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "RATE_LIMITED, true",
        "UNAUTHORIZED, true",
        "FORBIDDEN, true",
        "FORBIDDEN, false",
        "NOT_FOUND, true",
        "NOT_FOUND, false"
    })
    void shouldClassifyFieldErrorsBeforeTreatingProjectAsUnavailable(String errorType, boolean projectMissing) {
        var webClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                        .body("""
                                {"data":{"project":%s},"errors":[{"message":"Unavailable",
                                "path":%s,"extensions":{"code":"%s"}}]}
                                """.formatted(
                                        projectMissing ? "null" : "{\"id\":\"gid://gitlab/Project/123\"}",
                                        projectMissing ? "[\"project\"]" : "[\"project\",\"group\"]",
                                        errorType))
                        .build()))
                .build();
        when(graphQlClientProvider.forScope(1L))
                .thenReturn(HttpGraphQlClient.builder(webClient)
                        .documentSource(name -> Mono.just("query { project(fullPath: \"course/project\") { id } }"))
                        .build());

        assertThatThrownBy(() -> service.fetchProject(1L, "course/project"))
                .isInstanceOf(
                        (errorType.equals("NOT_FOUND")
                                                || errorType.equals("FORBIDDEN")
                                                || errorType.equals("UNAUTHORIZED"))
                                        && projectMissing
                                ? RepositoryNotFoundOnGitProviderException.class
                                : GitLabSyncException.class);
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void shouldReadAProjectOnlyWithTheTokenAndServerTheCallerReadTogether(boolean partial) {
        var webClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                        .body("""
                                {"data":{"project":{"id":"gid://gitlab/Project/123","fullPath":"course/project"}}%s}
                                """.formatted(
                                        partial
                                                ? ",\"errors\":[{\"message\":\"Partial\",\"path\":[\"project\",\"group\"]}]"
                                                : ""))
                        .build()))
                .build();
        when(graphQlClientProvider.forScope(1L, "synthetic-token", "https://gitlab.example.test"))
                .thenReturn(HttpGraphQlClient.builder(webClient)
                        .documentSource(
                                name -> Mono.just("query { project(fullPath: \"course/project\") { id fullPath } }"))
                        .build());

        if (partial) {
            // The same complete-answer rule as the scope's own read: a partial answer confirms nothing.
            assertThatThrownBy(() -> service.fetchProject(
                            1L, "synthetic-token", "https://gitlab.example.test", "course/project"))
                    .isInstanceOf(GitLabSyncException.class);
        } else {
            assertThat(service.fetchProject(1L, "synthetic-token", "https://gitlab.example.test", "course/project"))
                    .hasValueSatisfying(
                            project -> assertThat(project.fullPath()).isEqualTo("course/project"));
        }
        // The scope's token and server are not resolved again on their own.
        verify(graphQlClientProvider, never()).forScope(anyLong());
    }

    @Nested
    class SyncProject {

        @Test
        void nullProjectPath_returnsEmpty() {
            Optional<Repository> result = service.syncProject(1L, null);
            assertThat(result).isEmpty();
            verify(graphQlClientProvider, never()).acquirePermission();
        }

        @Test
        void blankProjectPath_returnsEmpty() {
            Optional<Repository> result = service.syncProject(1L, "  ");
            assertThat(result).isEmpty();
            verify(graphQlClientProvider, never()).acquirePermission();
        }

        @Test
        void successfulSync_returnsRepositoryWithGroup() {
            var groupData = new GitLabGroupResponse(
                    "gid://gitlab/Group/42",
                    "my-org",
                    "My Org",
                    null,
                    "https://gitlab.com/my-org",
                    null,
                    "public",
                    null);
            var projectData = new GitLabProjectResponse(
                    "gid://gitlab/Project/123",
                    "my-org/my-project",
                    "my-project",
                    "https://gitlab.com/my-org/my-project",
                    "Description",
                    "public",
                    false,
                    "2024-01-15T10:30:00Z",
                    null,
                    groupData,
                    new GitLabProjectResponse.RepositoryInfo("main"));

            mockGraphQlProjectResponse(projectData);

            Organization org = new Organization();
            org.setId(42L);
            when(groupProcessor.processId(any(GitLabGroupResponse.class), anyLong()))
                    .thenReturn(org.getId());

            Repository repo = new Repository();
            repo.setId(123L);
            repo.setNameWithOwner("my-org/my-project");
            when(projectProcessor.processGraphQlResponse(any(), any(), any(), any()))
                    .thenReturn(new Result(true, repo));

            Optional<Repository> result = service.syncProject(1L, "my-org/my-project");

            assertThat(result).isPresent();
            assertThat(result.get().getId()).isEqualTo(123L);
            verify(graphQlClientProvider).acquirePermission();
            verify(graphQlClientProvider).recordSuccess();
            verify(groupProcessor).processId(groupData, TEST_PROVIDER_ID);
            verify(projectProcessor).processGraphQlResponse(eq(projectData), eq(org.getId()), any(), any());
        }

        @Test
        void projectWithoutGroup_syncsWithNullOrg() {
            originalConnection = GitLabAdmissionTestFixtures.connection(projectAdmission, 1L, TEST_PROVIDER_ID, "user");
            var projectData = new GitLabProjectResponse(
                    "gid://gitlab/Project/456",
                    "user/personal-project",
                    "personal-project",
                    "https://gitlab.com/user/personal-project",
                    null,
                    "private",
                    false,
                    null,
                    null,
                    null, // no group
                    null);

            mockGraphQlProjectResponse(projectData);

            Repository repo = new Repository();
            repo.setId(456L);
            when(projectProcessor.processGraphQlResponse(any(), any(), any(), any()))
                    .thenReturn(new Result(true, repo));

            Optional<Repository> result = service.syncProject(1L, "user/personal-project");

            assertThat(result).isPresent();
            verify(groupProcessor, never()).processId(any(), anyLong());
            verify(projectProcessor).processGraphQlResponse(eq(projectData), eq(null), any(), any());
        }

        @Test
        void projectNotFound_returnsEmpty() {
            mockGraphQlProjectResponse(null);

            Optional<Repository> result = service.syncProject(1L, "non-existent/project");

            assertThat(result).isEmpty();
            verify(projectProcessor, never()).processGraphQlResponse(any(), any(), any(), any());
        }

        @Test
        void invalidResponse_returnsEmptyAndRecordsFailure() {
            HttpGraphQlClient client = mock(HttpGraphQlClient.class);
            when(graphQlClientProvider.forScope(any())).thenReturn(client);

            ClientGraphQlResponse invalidResponse = mock(ClientGraphQlResponse.class);
            lenient().when(invalidResponse.isValid()).thenReturn(false);
            lenient().when(invalidResponse.getErrors()).thenReturn(List.of());

            // Override the default CONTINUE with ABORT for this invalid response
            when(responseHandler.handle(eq(invalidResponse), anyString(), any()))
                    .thenReturn(new HandleResult(HandleResult.Action.ABORT, null));

            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.documentName(anyString())).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(invalidResponse));

            Optional<Repository> result = service.syncProject(1L, "my-org/my-project");

            assertThat(result).isEmpty();
            verify(graphQlClientProvider).recordFailure(any());
        }

        @Test
        void groupProcessorReturnsNull_abortsSync() {
            var groupData = new GitLabGroupResponse(
                    "gid://gitlab/Group/42",
                    "my-org",
                    "My Org",
                    null,
                    "https://gitlab.com/my-org",
                    null,
                    "public",
                    null);
            var projectData = new GitLabProjectResponse(
                    "gid://gitlab/Project/789",
                    "my-org/proj",
                    "proj",
                    "https://gitlab.com/my-org/proj",
                    null,
                    "public",
                    false,
                    null,
                    null,
                    groupData,
                    null);

            mockGraphQlProjectResponse(projectData);
            when(groupProcessor.processId(any(), anyLong())).thenReturn(null); // group processor rejects

            Optional<Repository> result = service.syncProject(1L, "my-org/proj");

            assertThat(result).isEmpty();
            verify(projectProcessor, never()).processGraphQlResponse(any(), any(), any(), any());
        }

        @Test
        void exception_returnsEmptyAndRecordsFailure() {
            when(graphQlClientProvider.forScope(any())).thenThrow(new RuntimeException("connection refused"));

            Optional<Repository> result = service.syncProject(1L, "my-org/my-project");

            assertThat(result).isEmpty();
            verify(graphQlClientProvider).recordFailure(any());
        }
    }

    @SuppressWarnings("unchecked")
    private void mockGraphQlProjectResponse(@Nullable GitLabProjectResponse projectResponse) {
        if (projectResponse != null) {
            GitLabAdmissionTestFixtures.discovery(
                    projectAdmission,
                    originalConnection,
                    Long.parseLong(
                            projectResponse.id().substring(projectResponse.id().lastIndexOf('/') + 1)),
                    Objects.requireNonNull(projectResponse.fullPath()),
                    "https://gitlab.com");
        }
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        when(graphQlClientProvider.forScope(any())).thenReturn(client);

        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        lenient().when(response.isValid()).thenReturn(true);

        ClientResponseField projectField = mock(ClientResponseField.class);
        when(projectField.toEntity(GitLabProjectResponse.class)).thenReturn(projectResponse);
        when(response.field("project")).thenReturn(projectField);

        GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
        when(client.documentName(anyString())).thenReturn(requestSpec);
        when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
        when(requestSpec.execute()).thenReturn(Mono.just(response));
    }
}
