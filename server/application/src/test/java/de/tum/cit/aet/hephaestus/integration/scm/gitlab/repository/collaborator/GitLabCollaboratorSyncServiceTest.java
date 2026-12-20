package de.tum.cit.aet.hephaestus.integration.scm.gitlab.repository.collaborator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.core.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.core.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.egress.SilentModeGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.integration.core.egress.SilentModeGraphQlInterceptor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabExceptionClassifier;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabRateLimitTracker;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.graphql.GitLabGraphQlConfig;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.credentials.GitLabCredentialHealth;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.credentials.GitLabCredentialHealthFilter;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabWorkspaceLinkService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncResult;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.RepositoryReadersProvider.ReaderListing;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class GitLabCollaboratorSyncServiceTest extends BaseUnitTest {

    /** A project member GitLab names, with developer access. */
    private static final String STUDENT = """
            {"user":{"id":"gid://gitlab/User/21","username":"student","name":"Student","avatarUrl":null,
             "webUrl":"https://gitlab.example.test/student","bot":false},
             "accessLevel":{"stringValue":"DEVELOPER","integerValue":30}}
            """;

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    /** What GitLab answers when it is asked who has access to the project: one answer for each request. */
    private List<ClientResponse> projectUsersAnswers = List.of(usersPage("", 21, 22, 23, 24), usersPage("", 21));

    private final List<String> usersAsked = new ArrayList<>();

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private RepositoryCollaboratorRepository collaboratorRepository;

    @Mock
    private RepositoryObservationStore observations;

    @Mock
    private GitLabWorkspaceLinkService workspaceLinkService;

    @Test
    void shouldLeaveASharedProjectsCollaboratorsToTheWorkspaceThatOwnsIt() {
        var service = new GitLabCollaboratorSyncService(
                collaboratorRepository,
                observations,
                graphQlClientProvider,
                mock(GitLabGraphQlResponseHandler.class),
                mock(GitLabUserService.class),
                mock(GitLabProperties.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                workspaceLinkService,
                projectAdmission,
                mock(GitLabProjectUsersClient.class));
        Repository project = new Repository();
        project.setId(11L);
        project.setNameWithOwner("course/intro/team-1/demo");
        project.setProvider(TestEntities.gitProvider(10L, IdentityProviderType.GITLAB));
        GitLabAdmissionTestFixtures.permit(projectAdmission, 2L, project, 7L);
        when(workspaceLinkService.mayWriteRepository(2L, project)).thenReturn(false);

        var result = service.syncCollaboratorsForRepository(2L, project);

        assertThat(result.isCompleted())
                .as("a reading this scope may not apply is not a complete answer")
                .isFalse();
        verifyNoInteractions(graphQlClientProvider, collaboratorRepository, observations);
    }

    @Test
    void shouldDiscardAListingAfterTheRepositoryAccessChanged() {
        Repository project = project();
        var users = mock(GitLabUserService.class);
        when(graphQlClientProvider.forScope(2L)).thenReturn(productionCodecClient(page(STUDENT)));
        when(observations.readersListed(eq(11L), notNull(), eq(0L))).thenReturn(false);

        var result = service(users).syncCollaboratorsForRepository(2L, project);

        assertThat(result).isEqualTo(SyncResult.completed(0));
        verifyNoInteractions(users, collaboratorRepository);
    }

    @Test
    void shouldGrantOnlyTheNamedMemberWhenTheProductionCodecsReadAPendingInvitationBesideThem() {
        Repository project = project();
        when(observations.readersListed(eq(11L), notNull(), eq(0L))).thenReturn(true);
        User student = user(21L, "student");
        List<RepositoryCollaborator> stored = stored(
                project,
                new RepositoryCollaborator(project, student, RepositoryCollaborator.Permission.READ),
                new RepositoryCollaborator(project, user(22L, "former"), RepositoryCollaborator.Permission.WRITE));
        GitLabUserService users = mock(GitLabUserService.class);
        // Only the named member resolves; a user derived from the invitation would stop the sync unresolved.
        when(users.findOrCreateUser(any(GitLabUserLookup.class), eq(10L)))
                .thenAnswer(invocation -> "student"
                                .equals(invocation
                                        .<GitLabUserLookup>getArgument(0)
                                        .username())
                        ? student
                        : null);
        when(graphQlClientProvider.forScope(2L)).thenReturn(productionCodecClient(page("""
                {"user":null,"accessLevel":{"stringValue":"DEVELOPER","integerValue":30}}
                """, STUDENT)));

        var result = service(users).syncCollaboratorsForRepository(2L, project);

        assertThat(result).isEqualTo(SyncResult.completed(1));
        assertThat(stored)
                .extracting(collaborator -> collaborator.getUser().getLogin(), RepositoryCollaborator::getPermission)
                .as("the complete listing grants the member and removes whom it no longer lists")
                .containsExactly(tuple("student", RepositoryCollaborator.Permission.WRITE));
        verify(observations).readersListed(eq(11L), notNull(), eq(0L));
    }

    /** An erasure admitted between the first check and the mirror lookup leaves no row: the listing stays complete. */
    @Test
    void shouldKeepTheListingCompleteWhenAMemberIsErasedBetweenTheCheckAndTheLookup() {
        Repository project = project();
        when(observations.readersListed(eq(11L), notNull(), eq(0L))).thenReturn(true);
        User student = user(21L, "student");
        List<RepositoryCollaborator> stored = stored(project);
        GitLabUserService users = mock(GitLabUserService.class);
        when(users.findOrCreateUser(any(GitLabUserLookup.class), eq(10L)))
                .thenAnswer(invocation -> "student"
                                .equals(invocation
                                        .<GitLabUserLookup>getArgument(0)
                                        .username())
                        ? student
                        : null);
        // The late member is not erased at the first check, and erased by the time the lookup finds no row.
        var lateChecks = new AtomicInteger();
        when(users.isErased(any(GitLabUserLookup.class), eq(10L)))
                .thenAnswer(invocation -> "late"
                                .equals(invocation
                                        .<GitLabUserLookup>getArgument(0)
                                        .username())
                        && lateChecks.incrementAndGet() > 1);
        when(graphQlClientProvider.forScope(2L)).thenReturn(productionCodecClient(page(STUDENT, """
                {"user":{"id":"gid://gitlab/User/24","username":"late","name":"Late","avatarUrl":null,
                 "webUrl":"https://gitlab.example.test/late","bot":false},
                 "accessLevel":{"stringValue":"DEVELOPER","integerValue":30}}
                """)));

        var result = service(users).syncCollaboratorsForRepository(2L, project);

        assertThat(result).isEqualTo(SyncResult.completed(1));
        assertThat(lateChecks.get()).isEqualTo(2);
        assertThat(stored)
                .extracting(collaborator -> collaborator.getUser().getLogin())
                .as("the student is granted and the erased member is left out")
                .containsExactly("student");
    }

    @ParameterizedTest(name = "{index}: {0}")
    @ValueSource(
            strings = {
                "{\"accessLevel\":{\"stringValue\":\"DEVELOPER\",\"integerValue\":30}}",
                "{\"user\":{\"id\":\"gid://gitlab/User/23\"},"
                        + "\"accessLevel\":{\"stringValue\":\"DEVELOPER\",\"integerValue\":30}}"
            })
    void shouldKeepEveryCollaboratorWhenTheProductionCodecsReadAMemberWithNoReadableUser(String member) {
        Repository project = project();
        List<RepositoryCollaborator> stored = stored(
                project,
                new RepositoryCollaborator(project, user(21L, "student"), RepositoryCollaborator.Permission.READ),
                new RepositoryCollaborator(project, user(22L, "former"), RepositoryCollaborator.Permission.WRITE));
        GitLabUserService users = mock(GitLabUserService.class);
        when(graphQlClientProvider.forScope(2L)).thenReturn(productionCodecClient(page(member, STUDENT)));

        var result = service(users).syncCollaboratorsForRepository(2L, project);

        assertThat(result.isCompleted()).isFalse();
        assertThat(stored)
                .extracting(collaborator -> collaborator.getUser().getLogin(), RepositoryCollaborator::getPermission)
                .containsExactly(
                        tuple("student", RepositoryCollaborator.Permission.READ),
                        tuple("former", RepositoryCollaborator.Permission.WRITE));
        verifyNoInteractions(users);
        verify(observations).readersUnlisted(11L);
        verify(observations, never()).readersListed(anyLong(), any(), anyLong());
    }

    /**
     * A Reporter whom GitLab now lists with another role. Guest (10) cannot read code. Planner (15) has no mapping, and
     * its unknown role must replace the old one, not keep it.
     */
    @ParameterizedTest(name = "{index}: access level {0} reads code: {1}")
    @CsvSource({"10, false", "15, false", "20, true", "30, true"})
    void shouldProveAReaderOnlyWhenTheRoleGitLabListsReadsCode(int accessLevel, boolean readsCode) {
        Repository project = project();
        when(observations.readersListed(eq(11L), notNull(), eq(0L))).thenReturn(true);
        User student = user(21L, "student");
        List<RepositoryCollaborator> stored =
                stored(project, new RepositoryCollaborator(project, student, RepositoryCollaborator.Permission.TRIAGE));
        GitLabUserService users = mock(GitLabUserService.class);
        when(users.findOrCreateUser(any(GitLabUserLookup.class), eq(10L))).thenReturn(student);
        when(graphQlClientProvider.forScope(2L))
                .thenReturn(productionCodecClient(
                        page(STUDENT.replace("\"integerValue\":30", "\"integerValue\":" + accessLevel))));

        var result = service(users).syncCollaboratorsForRepository(2L, project);

        assertThat(result).isEqualTo(SyncResult.completed(1));
        assertThat(stored)
                .singleElement()
                .extracting(RepositoryCollaborator::getPermission)
                .matches(permission -> RepositoryCollaborator.Permission.readingWork(IdentityProviderType.GITLAB)
                                .contains(permission)
                        == readsCode);
    }

    /**
     * A listing proves who reads the project the monitor names by id. When the path now leads to another project, or
     * GitLab names none, the listing stores nothing and does not complete.
     */
    @ParameterizedTest(name = "{index}: {0}")
    @ValueSource(strings = {"gid://gitlab/Project/12", ""})
    void shouldStoreNothingWhenTheListingIsForAnotherProject(String projectId) {
        Repository project = project();
        List<RepositoryCollaborator> stored = stored(
                project,
                new RepositoryCollaborator(project, user(22L, "former"), RepositoryCollaborator.Permission.WRITE));
        GitLabUserService users = mock(GitLabUserService.class);
        String page = page(STUDENT);
        String body = projectId.isEmpty()
                ? page.replace("\"id\":\"gid://gitlab/Project/11\",", "")
                : page.replace("gid://gitlab/Project/11", projectId);
        when(graphQlClientProvider.forScope(2L)).thenReturn(productionCodecClient(body));

        var result = service(users).syncCollaboratorsForRepository(2L, project);

        assertThat(result.isCompleted()).isFalse();
        assertThat(stored)
                .extracting(collaborator -> collaborator.getUser().getLogin(), RepositoryCollaborator::getPermission)
                .containsExactly(tuple("former", RepositoryCollaborator.Permission.WRITE));
        verifyNoInteractions(users);
        verify(observations).readersUnlisted(11L);
        verify(observations, never()).readersListed(anyLong(), any(), anyLong());
    }

    /**
     * The people of an invited group read the project, but they are neither collaborators nor team members: the listing
     * of readers names them by GitLab's id and resolves nobody to a mirrored profile. Guest (10) and Planner (15) do not
     * read code.
     */
    @Test
    void shouldNameEveryReaderByIdAndStoreNobody() throws InterruptedException {
        GitLabUserService users = mock(GitLabUserService.class);
        List<Map<String, Object>> asked = new ArrayList<>();
        when(graphQlClientProvider.forScope(2L))
                .thenReturn(
                        productionCodecClient(page(STUDENT, member(22, 10), member(23, 15), member(24, 20)), asked));

        assertThat(service(users).listReaders(2L, "course/project", 11L))
                .isEqualTo(new ReaderListing.Listed(Set.of(21L, 24L)));

        assertThat(asked)
                .singleElement()
                .extracting(variables -> variables.get("relations"))
                .isEqualTo(List.of("DIRECT", "INHERITED", "INVITED_GROUPS", "SHARED_INTO_ANCESTORS"));
        verifyNoInteractions(users, collaboratorRepository, observations);
    }

    /** Some GitLab versions list a person who only asked to join an invited group like its members. */
    @Test
    void shouldCountAListedMemberAsAReaderOnlyWhenGitLabLetsThePersonOpenTheProject() throws InterruptedException {
        projectUsersAnswers = List.of(usersPage("2", 21, 23), usersPage("", 24, 25));
        when(graphQlClientProvider.forScope(2L))
                .thenReturn(productionCodecClient(
                        page(STUDENT, member(22, 30), member(23, 10), member(24, 30), member(26, 50))));

        assertThat(service(mock(GitLabUserService.class)).listReaders(2L, "course/project", 11L))
                .as("22 and 26 have no access, 23 is a guest, and 25 is no listed member")
                .isEqualTo(new ReaderListing.Listed(Set.of(21L, 24L)));

        assertThat(usersAsked)
                .containsExactly(
                        "https://gitlab.example.test/api/v4/projects/11/users?per_page=100&page=1",
                        "https://gitlab.example.test/api/v4/projects/11/users?per_page=100&page=2");
        // The members must come last: only then does the list hold the role that GitLab grants on the project.
        InOrder order = inOrder(graphQlClientProvider);
        for (int page = 1; page <= 2; page++) {
            order.verify(graphQlClientProvider).waitIfRateLimitLow(2L);
            order.verify(graphQlClientProvider).updateRateLimit(eq(2L), notNull());
        }
        order.verify(graphQlClientProvider).forScope(2L);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            nullValues = "none",
            value = {
                "401 | none | {\"message\":\"401 Unauthorized\"} | NOT_LISTABLE",
                "403 | none | {\"message\":\"403 Forbidden\"} | NOT_LISTABLE",
                "404 | none | {\"message\":\"404 Project Not Found\"} | NOT_LISTABLE",
                "429 | none | {\"message\":\"Retry later\"} | RATE_LIMITED",
                "500 | none | {\"message\":\"500 Internal Server Error\"} | LISTING_INCOMPLETE",
                "200 | none | [{\"id\":21}] | LISTING_INCOMPLETE",
                "200 | 3 | [{\"id\":21}] | LISTING_INCOMPLETE",
                "200 | `` | [{\"username\":\"student\"}] | LISTING_INCOMPLETE",
                "200 | `` | <html></html> | LISTING_INCOMPLETE",
            })
    void shouldProveNoReaderWhenGitLabDoesNotSayWhoHasAccess(
            int status, @Nullable String nextPage, String body, String outcome) throws InterruptedException {
        projectUsersAnswers = List.of(users(HttpStatus.valueOf(status), nextPage, body));

        assertThat(service(mock(GitLabUserService.class)).listReaders(2L, "course/project", 11L))
                .isEqualTo(
                        "NOT_LISTABLE".equals(outcome)
                                ? new ReaderListing.NotListable()
                                : new ReaderListing.Stopped(ProofReason.valueOf(outcome)));
        verify(graphQlClientProvider, never()).forScope(anyLong());
    }

    @Test
    void shouldStopTheListingOfReadersWhenAMemberIsUnreadableOrThePathNamesAnotherProject()
            throws InterruptedException {
        var service = service(mock(GitLabUserService.class));
        when(graphQlClientProvider.forScope(2L))
                .thenReturn(productionCodecClient(
                        page(STUDENT, "{\"accessLevel\":{\"stringValue\":\"DEVELOPER\",\"integerValue\":30}}")))
                .thenReturn(productionCodecClient(page(STUDENT)));

        assertThat(service.listReaders(2L, "course/project", 11L))
                .as("a member that names nobody")
                .isEqualTo(new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
        assertThat(service.listReaders(2L, "course/project", 12L))
                .as("the path names project 11 now")
                .isEqualTo(new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
    }

    /**
     * GitLab gives one answer for a project that does not exist and for one that the token may not see, and it ends
     * what an earlier listing proved. An error that says nothing about access only stops the listing.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "200 | {\"data\":{\"project\":null}} | true",
                "200 | {\"data\":{\"project\":{\"id\":\"gid://gitlab/Project/11\",\"projectMembers\":null}}} | true",
                "200 | {\"data\":{\"project\":null},\"errors\":[{\"message\":\"The resource that you are attempting to"
                        + " access does not exist or you don't have permission to perform this action\"}]} | true",
                "200 | {\"data\":null,\"errors\":[{\"message\":\"Denied\",\"extensions\":{\"code\":\"FORBIDDEN\"}}]}"
                        + " | true",
                "401 | {} | true",
                "403 | {} | true",
                "200 | {\"data\":{\"project\":null},\"errors\":[{\"message\":\"Internal server error\"}]} | false",
                "200 | {\"data\":null,\"errors\":[{\"message\":\"Timeout on validation of query\"}]} | false",
                "200 | {\"data\":{}} | false",
                "200 | {\"data\":null} | false",
                "500 | {} | false",
            })
    void shouldTellARefusalFromAListingThatStopped(int status, String body, boolean refused)
            throws InterruptedException {
        when(graphQlClientProvider.forScope(2L))
                .thenReturn(productionCodecClient(HttpStatus.valueOf(status), body, new ArrayList<>()));

        assertThat(service(mock(GitLabUserService.class)).listReaders(2L, "course/project", 11L))
                .isEqualTo(
                        refused
                                ? new ReaderListing.NotListable()
                                : new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
    }

    private static String member(long id, int accessLevel) {
        return STUDENT.replace("User/21", "User/" + id)
                .replace("\"integerValue\":30", "\"integerValue\":" + accessLevel);
    }

    private GitLabCollaboratorSyncService service(GitLabUserService users) {
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        lenient().when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new GitLabCollaboratorSyncService(
                collaboratorRepository,
                observations,
                graphQlClientProvider,
                new GitLabGraphQlResponseHandler(mock(GitLabExceptionClassifier.class)),
                users,
                new GitLabProperties(
                        "https://gitlab.example.test",
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(60),
                        Duration.ZERO,
                        Duration.ofMinutes(5)),
                new TransactionTemplate(transactions),
                workspaceLinkService,
                projectAdmission,
                projectUsers());
    }

    /** The production client of the project's users, answered by {@link #projectUsersAnswers} page by page. */
    private GitLabProjectUsersClient projectUsers() {
        var tokens = mock(GitLabTokenService.class);
        lenient().when(tokens.resolveServerUrl(2L)).thenReturn("https://gitlab.example.test");
        lenient().when(tokens.getAccessToken(2L)).thenReturn("workspace-token");
        return new GitLabProjectUsersClient(
                tokens,
                graphQlClientProvider,
                () -> WebClient.builder().exchangeFunction(request -> {
                    usersAsked.add(request.url().toString());
                    assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION))
                            .isEqualTo("Bearer workspace-token");
                    return Mono.just(projectUsersAnswers.get(usersAsked.size() - 1));
                }));
    }

    private static ClientResponse usersPage(String nextPage, long... ids) {
        return users(
                HttpStatus.OK,
                nextPage,
                LongStream.of(ids).mapToObj("{\"id\":%d}"::formatted).toList().toString());
    }

    /** @param nextPage GitLab's X-Next-Page header, blank on the last page, or null to leave it out */
    private static ClientResponse users(HttpStatus status, @Nullable String nextPage, String body) {
        var response = ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body);
        return (nextPage == null ? response : response.header("X-Next-Page", nextPage)).build();
    }

    private Repository project() {
        Repository project = new Repository();
        project.setId(11L);
        project.setNameWithOwner("course/intro/team-1/demo");
        project.setProvider(TestEntities.gitProvider(10L, IdentityProviderType.GITLAB));
        GitLabAdmissionTestFixtures.permit(projectAdmission, 2L, project, 7L);
        when(workspaceLinkService.mayWriteRepository(2L, project)).thenReturn(true);
        return project;
    }

    private static User user(long id, String login) {
        User user = new User();
        user.setId(id);
        user.setLogin(login);
        return user;
    }

    /** The collaborators stored for {@code project}, changed only through the repository's save and delete. */
    private List<RepositoryCollaborator> stored(Repository project, RepositoryCollaborator... collaborators) {
        List<RepositoryCollaborator> stored = new ArrayList<>(List.of(collaborators));
        lenient()
                .when(collaboratorRepository.findByRepositoryIdAndUserId(eq(project.getId()), anyLong()))
                .thenAnswer(invocation -> stored.stream()
                        .filter(collaborator ->
                                Objects.equals(collaborator.getUser().getId(), invocation.<Long>getArgument(1)))
                        .findFirst());
        lenient()
                .when(collaboratorRepository.save(any(RepositoryCollaborator.class)))
                .thenAnswer(invocation -> {
                    RepositoryCollaborator saved = invocation.getArgument(0);
                    if (!stored.contains(saved)) stored.add(saved);
                    return saved;
                });
        lenient()
                .when(collaboratorRepository.findByRepository_Id(project.getId()))
                .thenAnswer(invocation -> List.copyOf(stored));
        lenient()
                .doAnswer(invocation -> stored.remove(invocation.<RepositoryCollaborator>getArgument(0)))
                .when(collaboratorRepository)
                .delete(any(RepositoryCollaborator.class));
        return stored;
    }

    private static String page(String... members) {
        return """
                {"data":{"project":{"id":"gid://gitlab/Project/11","projectMembers":{
                 "pageInfo":{"hasNextPage":false,"endCursor":null},"nodes":[%s]}}}}
                """.formatted(String.join(",", members));
    }

    /**
     * The GitLab GraphQL client that {@link GitLabGraphQlConfig} builds, answered with {@code body}. Its mapper omits
     * null values and null map entries, as the application's mapper is configured to; this unit setup builds it here
     * and does not load the application context. A last filter returns the body in place of the connector, so nothing
     * leaves the test.
     */
    private static HttpGraphQlClient productionCodecClient(String body) {
        return productionCodecClient(body, new ArrayList<>());
    }

    /** @param asked receives the variables of each request */
    private static HttpGraphQlClient productionCodecClient(String body, List<Map<String, Object>> asked) {
        return productionCodecClient(HttpStatus.OK, body, asked);
    }

    private static HttpGraphQlClient productionCodecClient(
            HttpStatus status, String body, List<Map<String, Object>> asked) {
        JsonMapper omittingNulls = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion
                        .withValueInclusion(JsonInclude.Include.NON_NULL)
                        .withContentInclusion(JsonInclude.Include.NON_NULL))
                .build();
        var config = new GitLabGraphQlConfig(
                new GitLabRateLimitTracker(new SimpleMeterRegistry()),
                new ScmServerEndpointPolicy(
                        new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())),
                Clock.systemUTC());
        // The application's builder carries the credential health filter through its customizer.
        var health = new GitLabCredentialHealthFilter(
                new StaticListableBeanFactory().getBeanProvider(GitLabCredentialHealth.class));
        var webClient =
                config.gitLabGraphQlWebClient(omittingNulls, WebClient.builder().filter(health.filter()));
        return config.gitLabGraphQlClient(
                        webClient,
                        new SilentModeGraphQlClientFactory(
                                new SilentModeGraphQlInterceptor(mock(OutboundEgressGuard.class))))
                .mutate()
                .url("https://gitlab.example.test/api/graphql")
                .interceptor(new GraphQlClientInterceptor() {
                    @Override
                    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                        asked.add(request.getVariables());
                        return chain.next(request);
                    }
                })
                .webClient(builder -> builder.filter((request, next) -> Mono.just(ClientResponse.create(status)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body(body)
                        .build())))
                .build();
    }
}
