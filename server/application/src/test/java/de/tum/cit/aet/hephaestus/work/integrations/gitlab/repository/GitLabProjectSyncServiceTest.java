package de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository;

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

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabGroupProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Result;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.Credential;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.RepositoryReads;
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
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabProjectSyncServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final long TEST_PROVIDER_ID = 100L;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    @Mock
    private GitLabProjectProcessor projectProcessor;

    @Mock
    private GitLabGroupProcessor groupProcessor;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private RepositoryObservationStore observations;

    private static final String SERVER = "https://gitlab.com";

    private final GitLabSyncProperties gitLabProperties =
            new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(10));

    private GitLabProjectSyncService service;
    private GitLabProjectAdmission.ConnectionRead originalConnection;

    @BeforeEach
    void setUp() {
        originalConnection = GitLabAdmissionTestFixtures.connection(projectAdmission, 1L, TEST_PROVIDER_ID, "my-org");
        lenient()
                .when(identityProviders.findId(IdentityProviderType.GITLAB, "https://gitlab.com"))
                .thenReturn(Optional.of(TEST_PROVIDER_ID));

        // Default: responseHandler.handle() returns CONTINUE (valid response)
        lenient()
                .when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
        var real = new GitLabGraphQlResponseHandler(new SimpleMeterRegistry());
        lenient()
                .when(responseHandler.errorIn(any()))
                .thenAnswer(call -> real.errorIn(call.<ClientGraphQlResponse>getArgument(0)));

        service = newService(request -> Mono.error(new AssertionError("no REST request")));
    }

    private GitLabProjectSyncService newService(ExchangeFunction answers) {
        return newService(GitLabCallsFixture.answeredBy(mock(StoredCredentials.class), answers));
    }

    private GitLabProjectSyncService newService(GitLabCalls gitlab) {
        return new GitLabProjectSyncService(
                graphQlClientProvider,
                responseHandler,
                projectProcessor,
                groupProcessor,
                gitLabProperties,
                identityProviders,
                projectAdmission,
                gitlab,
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
        assertThat(publicProjectResponse(status, message).isPublicProjectMissing(SERVER, 42L))
                .isEqualTo(missing);
    }

    @Test
    void shouldKeepASecondaryLimitDistinctFromPublicAccessLoss() {
        assertThatThrownBy(() -> publicProjectResponse(HttpStatus.FORBIDDEN, "secondary rate limit")
                        .isPublicProjectMissing(SERVER, 42L))
                .isInstanceOf(ProviderReply.ThrottleException.class);
    }

    @Test
    void shouldLeavePublicProjectRateLimitingOnTheRetryPath() {
        assertThatThrownBy(() -> publicProjectResponse(HttpStatus.TOO_MANY_REQUESTS, "Try later")
                        .isPublicProjectMissing(SERVER, 42L))
                .isInstanceOf(ProviderReply.ThrottleException.class);
    }

    private GitLabProjectSyncService publicProjectResponse(HttpStatus status, String message) {
        return publicProjectResponse(SERVER, status, message);
    }

    private GitLabProjectSyncService publicProjectResponse(String server, HttpStatus status, String message) {
        return newService(request -> {
            assertThat(request.url()).hasToString(server + "/api/v4/projects/42");
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isNull();
            assertThat(request.headers().getFirst("PRIVATE-TOKEN")).isNull();
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{\"message\":\"" + message + "\"}")
                    .build());
        });
    }

    /** Two servers can give two projects the same id, so the question goes to the server of the connection. */
    @Test
    void shouldAskTheServerOfTheConnectionWhetherAProjectIsStillPublic() {
        var read = new GitLabProjectAdmission.ProjectRead(originalConnection, 11L, 42L, 7L);
        var credential = new Credential(originalConnection.connectionId(), 1L, 1L, 1L);
        var metadata = new ReadersRead(1L, 7L, 42L, TEST_PROVIDER_ID, 1L, Instant.EPOCH, credential);
        when(observations.isPublic(11L)).thenReturn(true);
        List<String> asked = new ArrayList<>();
        var service = newService(request -> {
            asked.add(request.url().toString());
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{}")
                    .build());
        });

        service.recheckPublicAccess(read, metadata);

        assertThat(asked).containsExactly(originalConnection.serverUrl() + "/api/v4/projects/42");
        verify(observations, never()).restrictPublicAccess(anyLong(), anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecheckPublicLossWithTheCurrentMonitorAndCredential(boolean rotated) {
        var read = new GitLabProjectAdmission.ProjectRead(originalConnection, 11L, 42L, 7L);
        var credential = new Credential(originalConnection.connectionId(), 1L, 1L, 1L);
        var current = rotated ? new Credential(originalConnection.connectionId(), 2L, 1L, 2L) : credential;
        var before = new ReadersRead(1L, 7L, 42L, TEST_PROVIDER_ID, 1L, Instant.EPOCH, credential);
        var after = new ReadersRead(1L, 7L, 42L, TEST_PROVIDER_ID, 2L, Instant.EPOCH, current);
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

        publicProjectResponse(originalConnection.serverUrl(), HttpStatus.NOT_FOUND, "404 Project Not Found")
                .recheckPublicAccess(read, before);

        if (rotated) verify(observations, never()).restrictPublicAccess(anyLong(), anyLong(), any());
        else verify(observations).restrictPublicAccess(TEST_PROVIDER_ID, 11L, Instant.EPOCH);
    }

    /** Only GitLab's own word opens a feature. A failed request leaves the previous observation to expire. */
    @ParameterizedTest
    @CsvSource({
        "OK, 42, enabled, private, disabled, ENABLED, PRIVATE, DISABLED",
        "OK, 42, disabled, enabled, private, DISABLED, ENABLED, PRIVATE",
        "OK, 42, public, , , , ,",
        "OK, 43, enabled, enabled, enabled, , ,",
        "NOT_FOUND, 42, enabled, enabled, enabled, , ,",
        "SERVICE_UNAVAILABLE, 42, enabled, enabled, enabled, , ,"
    })
    void shouldStoreOnlyTheFeatureAccessThatGitLabNames(
            HttpStatus status,
            long id,
            @Nullable String issues,
            @Nullable String mergeRequests,
            @Nullable String files,
            Repository.@Nullable FeatureAccess storedIssues,
            Repository.@Nullable FeatureAccess storedMergeRequests,
            Repository.@Nullable FeatureAccess storedFiles) {
        var read = new GitLabProjectAdmission.ProjectRead(originalConnection, 11L, 42L, 7L);
        when(observations.databaseTime()).thenReturn(Instant.EPOCH);
        doAnswer(invocation -> {
                    invocation.<Runnable>getArgument(1).run();
                    return true;
                })
                .when(projectAdmission)
                .runWrite(eq(read), any());
        var gitlab = GitLabCallsFixture.answeredBy(1L, "https://gitlab.example.test", "workspace-token", request -> {
            assertThat(request.url()).hasToString("https://gitlab.example.test/api/v4/projects/42");
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(
                            "{\"id\":%d,\"issues_access_level\":%s,\"merge_requests_access_level\":%s,\"repository_access_level\":%s}"
                                    .formatted(id, json(issues), json(mergeRequests), json(files)))
                    .build());
        });

        newService(gitlab).syncFeatureAccess(1L, read);

        if (status != HttpStatus.OK || id != 42) {
            verify(projectAdmission, never()).runWrite(eq(read), any());
        } else {
            verify(observations).featureAccess(11L, storedIssues, storedMergeRequests, storedFiles, Instant.EPOCH);
        }
    }

    private static String json(@Nullable String value) {
        return value == null ? "null" : '"' + value + '"';
    }

    /** GitLab answers 403 to every GraphQL request while the owner of the token is deactivated. */
    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404, 429})
    void shouldNotReportAProjectAsLostWhenGitLabRefusesTheWholeRequest(int status) {
        var webClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                        .body("unavailable")
                        .build()))
                .build();
        when(graphQlClientProvider.forScope(eq(1L), any()))
                .thenReturn(HttpGraphQlClient.builder(webClient)
                        .documentSource(name -> Mono.just("query { project(fullPath: \"course/project\") { id } }"))
                        .build());
        assertThatThrownBy(() -> service.fetchProject(1L, "course/project"))
                .isInstanceOf(GraphQlTransportException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "RATE_LIMITED, true, false",
        "UNAUTHORIZED, true, false",
        "FORBIDDEN, true, false",
        "FORBIDDEN, true, true",
        "FORBIDDEN, false, true",
        "NOT_FOUND, true, false",
        "NOT_FOUND, true, true",
        "NOT_FOUND, false, true"
    })
    void shouldClassifyFieldErrorsBeforeTreatingProjectAsUnavailable(
            String errorType, boolean projectMissing, boolean nestedError) {
        var webClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                        .body("""
                                {"data":{"project":%s},"errors":[{"message":"Unavailable",
                                "path":%s,"extensions":{"code":"%s"}}]}
                                """.formatted(
                                        projectMissing ? "null" : "{\"id\":\"gid://gitlab/Project/123\"}",
                                        nestedError ? "[\"project\",\"group\"]" : "[\"project\"]",
                                        errorType))
                        .build()))
                .build();
        when(graphQlClientProvider.forScope(eq(1L), any()))
                .thenReturn(HttpGraphQlClient.builder(webClient)
                        .documentSource(name -> Mono.just("query { project(fullPath: \"course/project\") { id } }"))
                        .build());

        assertThatThrownBy(() -> service.fetchProject(1L, "course/project"))
                .isInstanceOf(
                        (errorType.equals("NOT_FOUND")
                                                || errorType.equals("FORBIDDEN")
                                                || errorType.equals("UNAUTHORIZED"))
                                        && projectMissing
                                        && !nestedError
                                ? RepositoryNotFoundOnGitProviderException.class
                                : GitLabSyncException.class);
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void shouldReadAProjectWithTheAccessOfTheCaller(boolean partial) {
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
        var access = mock(GitLabCalls.Access.class);
        when(access.graphQl(any()))
                .thenReturn(HttpGraphQlClient.builder(webClient)
                        .documentSource(
                                name -> Mono.just("query { project(fullPath: \"course/project\") { id fullPath } }"))
                        .build());

        if (partial) {
            // The same complete-answer rule as the scope's own read: a partial answer confirms nothing.
            assertThatThrownBy(() -> service.fetchProject(access, "course/project"))
                    .isInstanceOf(GitLabSyncException.class);
        } else {
            assertThat(service.fetchProject(access, "course/project"))
                    .hasValueSatisfying(
                            project -> assertThat(project.fullPath()).isEqualTo("course/project"));
        }
        verify(graphQlClientProvider, never()).forScope(anyLong(), any());
    }

    @Nested
    class SyncProject {

        @Test
        void nullProjectPath_returnsEmpty() {
            Optional<Repository> result = service.syncProject(1L, SERVER, null);
            assertThat(result).isEmpty();
        }

        @Test
        void blankProjectPath_returnsEmpty() {
            Optional<Repository> result = service.syncProject(1L, SERVER, "  ");
            assertThat(result).isEmpty();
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
            when(projectProcessor.processGraphQlResponse(any(), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo));

            Optional<Repository> result = service.syncProject(1L, SERVER, "my-org/my-project");

            assertThat(result).isPresent();
            assertThat(result.get().getId()).isEqualTo(123L);
            verify(groupProcessor).processId(groupData, TEST_PROVIDER_ID);
            verify(projectProcessor).processGraphQlResponse(eq(projectData), eq(org.getId()), anyLong(), any());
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
            when(projectProcessor.processGraphQlResponse(any(), any(), anyLong(), any()))
                    .thenReturn(new Result(true, repo));

            Optional<Repository> result = service.syncProject(1L, SERVER, "user/personal-project");

            assertThat(result).isPresent();
            verify(groupProcessor, never()).processId(any(), anyLong());
            verify(projectProcessor).processGraphQlResponse(eq(projectData), eq(null), anyLong(), any());
        }

        @Test
        void projectNotFound_returnsEmpty() {
            mockGraphQlProjectResponse(null);

            Optional<Repository> result = service.syncProject(1L, SERVER, "non-existent/project");

            assertThat(result).isEmpty();
            verify(projectProcessor, never()).processGraphQlResponse(any(), any(), anyLong(), any());
        }

        @Test
        void shouldReturnEmptyWhenTheResponseIsInvalid() {
            HttpGraphQlClient client = mock(HttpGraphQlClient.class);
            when(graphQlClientProvider.forScope(any(), any())).thenReturn(client);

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

            Optional<Repository> result = service.syncProject(1L, SERVER, "my-org/my-project");

            assertThat(result).isEmpty();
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

            Optional<Repository> result = service.syncProject(1L, SERVER, "my-org/proj");

            assertThat(result).isEmpty();
            verify(projectProcessor, never()).processGraphQlResponse(any(), any(), anyLong(), any());
        }

        @Test
        void shouldReturnEmptyWhenTheRequestThrows() {
            when(graphQlClientProvider.forScope(any(), any())).thenThrow(new RuntimeException("connection refused"));

            Optional<Repository> result = service.syncProject(1L, SERVER, "my-org/my-project");

            assertThat(result).isEmpty();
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
        when(graphQlClientProvider.forScope(any(), any())).thenReturn(client);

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
