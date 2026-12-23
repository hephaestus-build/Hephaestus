package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipByLink;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceNamespaceReservation;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugHistoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugReservationRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceMembershipsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRepositoryMonitorsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.adapter.WorkspaceRootsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
class WorkspaceProvisioningServiceTest {

    private static final FirstSource.Confirmed AET_ORG =
            new FirstSource.Confirmed("https://github.com", "aet-org", 1100L, AccountType.ORG, null, List.of());

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Mock
    private WorkspaceService workspaceService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ErasedScmPeople erased;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private IdentityProviderLookup.Registration sourceNamespaces;

    @Mock
    private MembershipRepository workspaceMembershipRepository;

    @Mock
    private MembershipService workspaceMembershipService;

    @Mock
    private FirstSource gitHub;

    @Mock(answer = Answers.CALLS_REAL_METHODS, strictness = Mock.Strictness.LENIENT)
    private SourceConnections sources;

    private WorkspaceProvisioningService provisioningService;
    private WorkspaceSlugService workspaceSlugs;

    private WorkspaceProperties workspaceProperties;

    @BeforeEach
    void setUp() {
        workspaceSlugs = new WorkspaceSlugService(
                workspaceRepository,
                mock(WorkspaceSlugHistoryRepository.class),
                mock(WorkspaceSlugReservationRepository.class),
                mock(WorkspaceNamespaceReservation.class));
        workspaceProperties = new WorkspaceProperties(
                true,
                new WorkspaceProperties.DefaultProperties("aet-org", "pat-token", List.of()),
                false,
                null,
                WorkspaceProperties.CreationPolicy.SELF_SERVICE);

        provisioningService = new WorkspaceProvisioningService(
                workspaceProperties,
                roots(),
                roots(),
                monitors(),
                workspaceService,
                workspaceSlugs,
                userRepository,
                erased,
                identityProviders,
                sourceNamespaces,
                mock(PersonDataCopyFence.class),
                memberships(),
                workspaceMembershipService,
                List.of(gitHub),
                sources,
                new ScmServerEndpointPolicy(
                        new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())),
                WebClient.builder(),
                List.of(),
                new Transactions(),
                List.of());
    }

    /** Nothing else asks GitHub here: the owner is known and no repository is configured. */
    @Test
    void shouldCreateNothingForAKnownOwnerWhenGitHubRefusesTheToken() {
        User owner = new User();
        owner.setId(11L);
        owner.setNativeId(1100L);
        lenient()
                .when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(100L));
        lenient().when(userRepository.findByLoginAndProviderId("aet-org", 100L)).thenReturn(Optional.of(owner));
        when(workspaceRepository.existsByKind(WorkspaceKind.TEAM)).thenReturn(false);
        when(gitHub.kind()).thenReturn(IntegrationKind.GITHUB);
        when(gitHub.confirm(any())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(provisioningService::bootstrapDefaultPatWorkspace)
                .isInstanceOf(ResponseStatusException.class);

        verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
        verify(gitHub, never()).attach(anyLong(), any(), anyString());
    }

    private void gitHubConfirms() {
        when(gitHub.kind()).thenReturn(IntegrationKind.GITHUB);
        when(gitHub.confirm(new FirstSource.Request("aet-org", null, null, "pat-token", null)))
                .thenReturn(AET_ORG);
    }

    @Test
    void bootstrapDefaultPatWorkspace_addsAdminAsMember() throws Exception {
        gitHubConfirms();
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("aet-org");
        workspace.setDisplayName("AET Org");
        workspace.setId(1L);

        User owner = new User();
        owner.setId(11L);
        owner.setNativeId(1100L);
        owner.setLogin("aet-org");
        owner.setName("Owner");
        owner.setAvatarUrl("https://example.com/avatar.png");
        owner.setHtmlUrl("https://example.com");
        owner.setType(User.Type.USER);

        User admin = new User();
        admin.setId(99L);
        admin.setLogin("admin");
        admin.setName("Admin");
        admin.setAvatarUrl("https://example.com/admin.png");
        admin.setHtmlUrl("https://example.com/admin");
        admin.setType(User.Type.USER);

        IdentityProvider githubProvider = TestEntities.gitProvider(100L, IdentityProviderType.GITHUB);
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(Objects.requireNonNull(githubProvider.getId())));

        when(workspaceRepository.existsByKind(WorkspaceKind.TEAM)).thenReturn(false);
        when(workspaceMembershipService.accountIdForUser(admin.getId())).thenReturn(199L);
        when(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(1L, 199L))
                .thenReturn(Optional.empty());
        when(workspaceService.createWorkspace(anyString(), anyString(), anyString(), any(AccountType.class), anyLong()))
                .thenReturn(workspace);
        when(workspaceRepository.save(any(Workspace.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(workspaceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));
        when(userRepository.findByLoginAndProviderId("aet-org", 100L)).thenReturn(Optional.of(owner));
        when(userRepository.findByLogin("admin")).thenReturn(Optional.of(admin));

        provisioningService.bootstrapDefaultPatWorkspace();

        verify(workspaceMembershipService).createMembership(workspace, 199L, Membership.WorkspaceRole.ADMIN);
        verify(workspaceService).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());

        verify(gitHub).attach(1L, AET_ORG, "pat-token");
        assertThat(workspace.getId()).isEqualTo(1L);
    }

    @Test
    void bootstrapLeavesOutARepositoryThatNoWorkspaceMayHold() {
        gitHubConfirms();
        workspaceProperties = new WorkspaceProperties(
                true,
                new WorkspaceProperties.DefaultProperties("aet-org", "pat-token", List.of("aet-org/reports")),
                false,
                null,
                WorkspaceProperties.CreationPolicy.SELF_SERVICE);
        WorkspaceRepositoryExclusion reports = "aet-org/reports"::equalsIgnoreCase;
        provisioningService = new WorkspaceProvisioningService(
                workspaceProperties,
                roots(),
                roots(),
                monitors(),
                workspaceService,
                workspaceSlugs,
                userRepository,
                erased,
                identityProviders,
                sourceNamespaces,
                mock(PersonDataCopyFence.class),
                memberships(),
                workspaceMembershipService,
                List.of(gitHub),
                sources,
                new ScmServerEndpointPolicy(
                        new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())),
                WebClient.builder(),
                List.of(),
                new Transactions(),
                List.of(reports));
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("aet-org");
        workspace.setId(1L);
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(100L));
        User owner = new User();
        owner.setId(11L);
        owner.setNativeId(1100L);
        when(userRepository.findByLoginAndProviderId("aet-org", 100L)).thenReturn(Optional.of(owner));
        when(workspaceRepository.existsByKind(WorkspaceKind.TEAM)).thenReturn(false);
        when(workspaceService.createWorkspace(anyString(), anyString(), anyString(), any(AccountType.class), anyLong()))
                .thenReturn(workspace);
        when(workspaceRepository.save(any(Workspace.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(workspaceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));

        provisioningService.bootstrapDefaultPatWorkspace();

        verify(repositoryToMonitorRepository, never()).saveAndFlush(any());
        assertThat(workspace.getRepositoriesToMonitor()).isEmpty();
    }

    @Test
    void bootstrapDefaultPatWorkspace_noAdminPresent_doesNotInvokeMembershipCreation() {
        gitHubConfirms();
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("aet-org");
        workspace.setDisplayName("AET Org");
        workspace.setId(1L);

        User owner = new User();
        owner.setId(11L);
        owner.setNativeId(1100L);
        owner.setLogin("aet-org");
        owner.setName("Owner");
        owner.setAvatarUrl("https://example.com/avatar.png");
        owner.setHtmlUrl("https://example.com");
        owner.setType(User.Type.USER);

        IdentityProvider githubProvider = TestEntities.gitProvider(100L, IdentityProviderType.GITHUB);
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(Objects.requireNonNull(githubProvider.getId())));

        when(workspaceRepository.existsByKind(WorkspaceKind.TEAM)).thenReturn(false);
        when(workspaceService.createWorkspace(anyString(), anyString(), anyString(), any(AccountType.class), anyLong()))
                .thenReturn(workspace);
        when(workspaceRepository.save(any(Workspace.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(workspaceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));
        when(userRepository.findByLoginAndProviderId("aet-org", 100L)).thenReturn(Optional.of(owner));
        when(userRepository.findByLogin("admin")).thenReturn(Optional.empty());

        provisioningService.bootstrapDefaultPatWorkspace();

        verify(workspaceMembershipService, never())
                .createMembership(any(Workspace.class), anyLong(), any(Membership.WorkspaceRole.class));
    }

    @Test
    void ensureAdminMembershipIsAddedWhenWorkspaceAlreadyExists() {
        Workspace workspace = new Workspace();
        workspace.setId(42L);
        workspace.setWorkspaceSlug("ls1intum");
        workspace.setDisplayName("ls1intum");

        User admin = new User();
        admin.setId(99L);
        admin.setLogin("admin");
        admin.setName("Admin");
        admin.setAvatarUrl("https://example.com/admin.png");
        admin.setHtmlUrl("https://example.com/admin");
        admin.setType(User.Type.USER);

        when(workspaceRepository.existsByKind(WorkspaceKind.TEAM)).thenReturn(true);
        when(workspaceRepository.findByWorkspaceSlug("aet-org")).thenReturn(Optional.empty());
        when(workspaceRepository.findFirstByKindOrderByIdAsc(WorkspaceKind.TEAM))
                .thenReturn(Optional.of(workspace));
        when(userRepository.findByLogin("admin")).thenReturn(Optional.of(admin));
        when(workspaceMembershipService.accountIdForUser(admin.getId())).thenReturn(199L);
        when(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.getId(), 199L))
                .thenReturn(Optional.empty());

        provisioningService.bootstrapDefaultPatWorkspace();

        verify(workspaceMembershipService).createMembership(workspace, 199L, Membership.WorkspaceRole.ADMIN);
        verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
    }

    /** The default admin is optional: a refused identity is skipped, and the bootstrap goes on (#6185). */
    @Test
    void shouldSkipARefusedDefaultAdminAndFinishTheBootstrap() {
        Workspace workspace = new Workspace();
        workspace.setId(42L);
        workspace.setWorkspaceSlug("ls1intum");
        workspace.setDisplayName("ls1intum");
        User admin = new User();
        admin.setId(99L);
        admin.setLogin("admin");
        admin.setType(User.Type.USER);
        when(workspaceRepository.existsByKind(WorkspaceKind.TEAM)).thenReturn(true);
        when(workspaceRepository.findByWorkspaceSlug("aet-org")).thenReturn(Optional.empty());
        when(workspaceRepository.findFirstByKindOrderByIdAsc(WorkspaceKind.TEAM))
                .thenReturn(Optional.of(workspace));
        when(userRepository.findByLogin("admin")).thenReturn(Optional.of(admin));
        when(workspaceMembershipService.accountIdForUser(admin.getId()))
                .thenThrow(new HumanAccountRefusedException(HumanAccount.Refusal.ERASED));

        provisioningService.bootstrapDefaultPatWorkspace();

        verify(workspaceMembershipService, never())
                .createMembership(any(Workspace.class), anyLong(), any(Membership.WorkspaceRole.class));
    }

    @Test
    void gitLabBootstrapToleratesCaseDuplicateWhenActiveGitLabWorkspaceExists() {
        Workspace gitlabWorkspace = new Workspace();
        gitlabWorkspace.setId(10L);
        gitlabWorkspace.setAccountLogin("hephaestustest");
        Workspace githubDuplicate = new Workspace();
        githubDuplicate.setId(11L);
        githubDuplicate.setAccountLogin("HephaestusTest");

        workspaceProperties = new WorkspaceProperties(
                false,
                new WorkspaceProperties.DefaultProperties("", "", List.of()),
                true,
                new WorkspaceProperties.GitLabDefaultProperties("hephaestustest", "pat-token", "https://gitlab.lrz.de"),
                WorkspaceProperties.CreationPolicy.SELF_SERVICE);
        provisioningService = new WorkspaceProvisioningService(
                workspaceProperties,
                roots(),
                roots(),
                monitors(),
                workspaceService,
                workspaceSlugs,
                userRepository,
                erased,
                identityProviders,
                sourceNamespaces,
                mock(PersonDataCopyFence.class),
                memberships(),
                workspaceMembershipService,
                List.of(gitHub),
                sources,
                new ScmServerEndpointPolicy(
                        new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())),
                WebClient.builder(),
                List.of(),
                new Transactions(),
                List.of());
        when(workspaceRepository.findAllByAccountLoginIgnoreCase("hephaestustest"))
                .thenReturn(List.of(gitlabWorkspace, githubDuplicate));
        when(sources.findActive(10L)).thenReturn(Optional.of(gitLab(5L, 42L, "https://gitlab.lrz.de")));

        provisioningService.bootstrapDefaultGitLabPatWorkspace();

        verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "unstated",
            value = {"true, BOT", "false, USER", "unstated, unstated"})
    void shouldRecordAGitLabTokensOwnerAsTheBotOrPersonGitLabSaysTheyAre(@Nullable Boolean bot, @Nullable String type)
            throws Exception {
        try (MockWebServer gitlab = new MockWebServer()) {
            gitlab.start();
            String origin = "http://127.0.0.1:" + gitlab.getPort();
            MockEnvironment environment = new MockEnvironment().withProperty("hephaestus.e2e.scm-origin", origin);
            environment.setActiveProfiles("e2e");
            WorkspaceProvisioningService service = serviceWith(
                    new ScmServerEndpointPolicy(environment, WebClient.builder(), new ScmEgressProperties(List.of())),
                    origin,
                    "course");
            gitlab.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("{\"id\":90001,\"username\":\"ab12cde\",\"name\":\"Student\""
                            + (bot == null ? "" : ",\"bot\":" + bot)
                            + "}")
                    .build());
            when(identityProviders.findId(IdentityProviderType.GITLAB, origin)).thenReturn(Optional.of(5L));
            when(userRepository.findByLoginAndProviderId("course", 5L)).thenReturn(Optional.empty());
            User owner = new User();
            owner.setId(7L);
            // The owner is found by the native ID the upsert wrote, never by its login (#6185).
            when(userRepository.findByNativeIdAndProviderId(90001L, 5L)).thenReturn(Optional.of(owner));

            service.bootstrapDefaultGitLabPatWorkspace();
            verify(workspaceService)
                    .createWorkspace(anyString(), anyString(), eq("course"), eq(AccountType.ORG), eq(7L));

            verify(userRepository)
                    .upsertUser(
                            eq(90001L),
                            eq(5L),
                            eq("ab12cde"),
                            any(),
                            any(),
                            any(),
                            type == null ? isNull() : eq(type),
                            any(),
                            any(),
                            any());
        }
    }

    @Test
    void shouldRefuseAGitLabTokenWithNoUserIdentityBeforeTheMirrorWrite() {
        String origin = "https://gitlab.example.com";
        ScmServerEndpointPolicy endpoints = mock(ScmServerEndpointPolicy.class);
        WebClient client = WebClient.builder()
                .exchangeFunction(request -> {
                    if (request.url().getPath().endsWith("/user")) {
                        return Mono.just(
                                ClientResponse.create(HttpStatus.UNAUTHORIZED).build());
                    }
                    // The group answers, but a group ID is not a person's native ID (#6185).
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header("Content-Type", "application/json")
                            .body("{\"id\":42,\"name\":\"Test group\"}")
                            .build());
                })
                .build();
        when(endpoints.clientFor(origin)).thenReturn(client);
        when(identityProviders.findId(IdentityProviderType.GITLAB, origin)).thenReturn(Optional.of(5L));
        when(userRepository.findByLoginAndProviderId("test-group", 5L)).thenReturn(Optional.empty());
        WorkspaceProvisioningService service = serviceWith(endpoints, origin, "test-group");

        assertThatThrownBy(service::bootstrapDefaultGitLabPatWorkspace)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("has no user identity");

        verify(userRepository, never()).freeLoginConflicts(anyString(), anyLong(), anyLong());
        verify(userRepository, never())
                .upsertUser(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void shouldRefuseABootstrapTokenOfAnErasedPersonBeforeItFreesALogin() throws Exception {
        try (MockWebServer gitlab = new MockWebServer()) {
            gitlab.start();
            String origin = "http://127.0.0.1:" + gitlab.getPort();
            MockEnvironment environment = new MockEnvironment().withProperty("hephaestus.e2e.scm-origin", origin);
            environment.setActiveProfiles("e2e");
            WorkspaceProvisioningService service = serviceWith(
                    new ScmServerEndpointPolicy(environment, WebClient.builder(), new ScmEgressProperties(List.of())),
                    origin,
                    "course");
            gitlab.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("{\"id\":90001,\"username\":\"ab12cde\",\"name\":\"Student\"}")
                    .build());
            when(identityProviders.findId(IdentityProviderType.GITLAB, origin)).thenReturn(Optional.of(5L));
            when(userRepository.findByLoginAndProviderId("course", 5L)).thenReturn(Optional.empty());
            when(erased.erased(5L, 90001L)).thenReturn(true);

            assertThatThrownBy(service::bootstrapDefaultGitLabPatWorkspace)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("whose data was erased");

            verify(userRepository, never()).freeLoginConflicts(anyString(), anyLong(), anyLong());
            verify(userRepository, never())
                    .upsertUser(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
            verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
        }
    }

    @Test
    void shouldRefuseToReuseAnErasedPersonsRowThatHoldsTheBootstrapLogin() {
        gitHubConfirms();
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(100L));
        User holder = new User();
        holder.setId(11L);
        holder.setNativeId(4711L);
        when(userRepository.findByLoginAndProviderId("aet-org", 100L)).thenReturn(Optional.of(holder));
        when(workspaceRepository.existsByKind(WorkspaceKind.TEAM)).thenReturn(false);
        when(erased.erased(100L, 4711L)).thenReturn(true);

        assertThatThrownBy(provisioningService::bootstrapDefaultPatWorkspace)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("whose data was erased");

        verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
    }

    private WorkspaceProvisioningService serviceWith(ScmServerEndpointPolicy endpoints, String origin, String group) {
        var gitLab = mock(FirstSource.class);
        when(gitLab.kind()).thenReturn(IntegrationKind.GITLAB);
        when(gitLab.confirm(new FirstSource.Request(group, null, origin, "token", null)))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return new FirstSource.Confirmed(
                            origin, group, 42L, AccountType.ORG, RepositorySelection.ALL, List.of());
                });
        Workspace created = new Workspace();
        created.setId(91L);
        lenient()
                .when(workspaceService.createWorkspace(
                        anyString(), anyString(), eq(group), eq(AccountType.ORG), eq(7L)))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isTrue();
                    return created;
                });
        lenient().when(workspaceRepository.findByIdForUpdate(91L)).thenReturn(Optional.of(created));
        lenient()
                .when(workspaceRepository.save(any(Workspace.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        var settings = new WorkspaceProperties(
                false,
                null,
                true,
                new WorkspaceProperties.GitLabDefaultProperties(group, "token", origin),
                WorkspaceProperties.CreationPolicy.SELF_SERVICE);
        return new WorkspaceProvisioningService(
                settings,
                roots(),
                roots(),
                monitors(),
                workspaceService,
                workspaceSlugs,
                userRepository,
                erased,
                identityProviders,
                sourceNamespaces,
                mock(PersonDataCopyFence.class),
                memberships(),
                workspaceMembershipService,
                List.of(gitLab),
                sources,
                endpoints,
                WebClient.builder(),
                List.of(),
                new Transactions(),
                List.of());
    }

    private static class Transactions extends AbstractPlatformTransactionManager {
        private static final long serialVersionUID = 1L;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {}

        @Override
        protected void doCommit(DefaultTransactionStatus status) {}

        @Override
        protected void doRollback(DefaultTransactionStatus status) {}
    }

    private WorkspaceRootsAdapter roots() {
        return new WorkspaceRootsAdapter(workspaceRepository, workspaceMembershipService, mock());
    }

    private WorkspaceRepositoryMonitorsAdapter monitors() {
        return new WorkspaceRepositoryMonitorsAdapter(repositoryToMonitorRepository, workspaceRepository);
    }

    private WorkspaceMembershipsAdapter memberships() {
        return new WorkspaceMembershipsAdapter(
                workspaceMembershipRepository,
                workspaceRepository,
                workspaceMembershipService,
                mock(MembershipByLink.class),
                Clock.systemUTC(),
                mock(ConfigAuditPort.class));
    }
}
