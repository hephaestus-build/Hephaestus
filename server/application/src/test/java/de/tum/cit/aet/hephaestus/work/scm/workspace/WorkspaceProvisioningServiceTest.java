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
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
class WorkspaceProvisioningServiceTest {
    private static final String GITLAB = "https://gitlab.example.com";

    @Mock
    private FirstSource gitLab;

    @Mock
    private FirstSource.Attachment connection;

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
    private FirstSource firstSource;

    @Mock(answer = Answers.CALLS_REAL_METHODS, strictness = Mock.Strictness.LENIENT)
    private SourceConnections sources;

    private WorkspaceProvisioningService provisioningService;
    private WorkspaceSlugService workspaceSlugs;

    @BeforeEach
    void setUp() {
        workspaceSlugs = new WorkspaceSlugService(
                workspaceRepository,
                mock(WorkspaceSlugHistoryRepository.class),
                mock(WorkspaceSlugReservationRepository.class),
                mock(WorkspaceNamespaceReservation.class));
        provisioningService = startingWith(List.of(), List.of());
    }

    private WorkspaceProvisioningService startingWith(
            List<String> repositories, List<WorkspaceRepositoryExclusion> exclusions) {
        var workspaceProperties = new WorkspaceProperties(
                true,
                new WorkspaceProperties.DefaultProperties("aet-org", "pat-token", repositories),
                false,
                null,
                WorkspaceProperties.CreationPolicy.SELF_SERVICE);
        return new WorkspaceProvisioningService(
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
                firstSource,
                sources,
                new Transactions(),
                exclusions);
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
        when(firstSource.confirm(any())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(provisioningService::bootstrapDefaultPatWorkspace)
                .isInstanceOf(ResponseStatusException.class);

        verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
        verify(connection, never()).attach(anyLong());
    }

    /** The path of a renamed repository still leads to it, but the workspace would hold it under another name. */
    @ParameterizedTest
    @CsvSource({"0, aet-org/project", "9101, aet-org/renamed", ","})
    void shouldCreateNothingWhenTheToolDoesNotConfirmARepositoryOfTheSettings(
            @Nullable Long nativeId, @Nullable String path) {
        gitHubConfirms();
        provisioningService = startingWith(List.of(" aet-org/project "), List.of());
        when(firstSource.findRepository(any(), eq("aet-org/project")))
                .thenReturn(Optional.ofNullable(path)
                        .map(name -> new FirstSource.Repository(Objects.requireNonNull(nativeId), name)));
        User owner = new User();
        owner.setId(11L);
        when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(100L));
        when(userRepository.findByLoginAndProviderId("aet-org", 100L)).thenReturn(Optional.of(owner));

        assertThatThrownBy(provisioningService::bootstrapDefaultPatWorkspace)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "We could not verify the GitHub repository ID. Check the repository name and token access.");

        verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
    }

    private void gitHubConfirms() {
        when(firstSource.confirm(
                        new FirstSource.Request(IntegrationKind.GITHUB, "aet-org", null, null, "pat-token", null)))
                .thenReturn(new FirstSource.Confirmed(
                        "https://github.com", "aet-org", AccountType.ORG, null, List.of(), connection));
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

        verify(connection).attach(1L);
        assertThat(workspace.getId()).isEqualTo(1L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bootstrapLeavesOutARepositoryThatNoWorkspaceMayHold(boolean renamed) {
        gitHubConfirms();
        // A renamed repository is known by its ID only, which GitHub answers with.
        WorkspaceRepositoryExclusion reports = () -> Optional.of(new ExcludedRepository(
                IntegrationKind.GITHUB,
                "https://github.com",
                renamed ? "aet-org/old-reports" : "aet-org/reports",
                renamed ? 55L : null));
        lenient()
                .when(firstSource.findRepository(any(), eq("aet-org/reports")))
                .thenReturn(Optional.of(new FirstSource.Repository(55L, "aet-org/reports")));
        provisioningService = startingWith(List.of("aet-org/reports"), List.of(reports));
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

        var workspaceProperties = new WorkspaceProperties(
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
                firstSource,
                sources,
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
    void shouldRecordAGitLabTokensOwnerAsTheBotOrPersonGitLabSaysTheyAre(@Nullable Boolean bot, @Nullable String type) {
        gitLabNames(new FirstSource.Owner(90001L, "ab12cde", "Student", null, null, bot));
        when(identityProviders.findId(IdentityProviderType.GITLAB, GITLAB)).thenReturn(Optional.of(5L));
        when(userRepository.findByLoginAndProviderId("course", 5L)).thenReturn(Optional.empty());
        User owner = new User();
        owner.setId(7L);
        // The owner is found by the native ID the upsert wrote, never by its login (#6185).
        when(userRepository.findByNativeIdAndProviderId(90001L, 5L)).thenReturn(Optional.of(owner));

        gitLabService("course").bootstrapDefaultGitLabPatWorkspace();

        verify(workspaceService).createWorkspace(anyString(), anyString(), eq("course"), eq(AccountType.ORG), eq(7L));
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

    @Test
    void shouldStoreNothingWhenGitLabNamesNoOwner() {
        when(gitLab.findOwner(gitLabRequest("test-group"))).thenThrow(new IllegalStateException("no user identity"));
        when(identityProviders.findId(IdentityProviderType.GITLAB, GITLAB)).thenReturn(Optional.of(5L));
        when(userRepository.findByLoginAndProviderId("test-group", 5L)).thenReturn(Optional.empty());

        assertThatThrownBy(gitLabService("test-group")::bootstrapDefaultGitLabPatWorkspace)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no user identity");

        assertNoOwnerWasStored();
    }

    @Test
    void shouldRefuseABootstrapTokenOfAnErasedPersonBeforeItFreesALogin() {
        gitLabNames(new FirstSource.Owner(90001L, "ab12cde", "Student", null, null, null));
        when(identityProviders.findId(IdentityProviderType.GITLAB, GITLAB)).thenReturn(Optional.of(5L));
        when(userRepository.findByLoginAndProviderId("course", 5L)).thenReturn(Optional.empty());
        when(erased.erased(5L, 90001L)).thenReturn(true);

        assertThatThrownBy(gitLabService("course")::bootstrapDefaultGitLabPatWorkspace)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("whose data was erased");

        assertNoOwnerWasStored();
    }

    private void assertNoOwnerWasStored() {
        verify(userRepository, never()).freeLoginConflicts(anyString(), anyLong(), anyLong());
        verify(userRepository, never())
                .upsertUser(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(workspaceService, never()).createWorkspace(anyString(), anyString(), anyString(), any(), anyLong());
    }

    private void gitLabNames(FirstSource.Owner owner) {
        when(gitLab.findOwner(gitLabRequest("course"))).thenReturn(owner);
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

    private static FirstSource.Request gitLabRequest(String group) {
        return new FirstSource.Request(IntegrationKind.GITLAB, group, null, GITLAB, "token", null);
    }

    private WorkspaceProvisioningService gitLabService(String group) {
        when(gitLab.confirm(gitLabRequest(group))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return new FirstSource.Confirmed(
                    GITLAB, group, AccountType.ORG, RepositorySelection.ALL, List.of(), id -> {});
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
                new WorkspaceProperties.GitLabDefaultProperties(group, "token", GITLAB),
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
                gitLab,
                sources,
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
