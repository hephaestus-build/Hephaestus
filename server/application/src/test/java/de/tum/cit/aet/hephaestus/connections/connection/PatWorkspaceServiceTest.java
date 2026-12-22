package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.identity.GitLabWorkspaceInstance;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.RepositoryIdentityLookup.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.connections.spi.SelectedRepositoryVerifier;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.events.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.Created;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.MonitoredRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.NewWorkspace;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class PatWorkspaceServiceTest extends BaseUnitTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef";
    private static final String GITLAB = "https://gitlab.example.com";

    @Mock
    private WorkspaceCreation workspaceCreation;

    @Mock
    private WorkspaceQueryService workspaceQueries;

    @Mock
    private CurrentAccountUsers currentAccountUsers;

    @Mock
    private GitLabWorkspaceInstance gitLabWorkspaceInstance;

    @Mock
    private SelectedRepositoryVerifier gitLabVerifier;

    @Mock
    private ConnectionService connectionService;

    @Mock
    private ConfigAuditPort configAudit;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private PlatformTransactionManager transactionManager;

    private PatWorkspaceService service;

    @BeforeEach
    void setUp() {
        service = new PatWorkspaceService(
                workspaceCreation,
                workspaceQueries,
                currentAccountUsers,
                gitLabWorkspaceInstance,
                List.of(gitLabVerifier),
                connectionService,
                configAudit,
                Clock.fixed(Instant.parse("2026-09-05T08:00:00Z"), ZoneOffset.UTC),
                eventPublisher,
                transactionManager);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    /** Account 3, signed in, with one link on {@code serverUrl} of the given provider type. */
    private void signedInWithLink(String providerType, String serverUrl) {
        AccountPrincipal principal = () -> 3L;
        SecurityContextHolder.getContext().setAuthentication(new PreAuthenticatedAuthenticationToken(principal, null));
        when(currentAccountUsers.providerLinks(providerType)).thenReturn(List.of(serverUrl));
    }

    /** Re-entering a token is the way out for one the server cannot read, so it must not read it. */
    @Test
    void shouldRotateATokenWithoutReadingTheOldOne() {
        Workspace workspace = TestEntities.workspace(7L, "acme");
        Connection connection = new Connection(
                workspace, IntegrationKind.GITHUB, "acme", new ConnectionConfig.GitHubPatConfig("x", "x", Set.of()));
        connection.setCredentials(new BearerToken("ghp-old", null), new CredentialBundleConverter(KEY));
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(workspaceQueries.holdsSlug(7L, "acme")).thenReturn(true);
        when(connectionService.findActiveProviderKind(7L)).thenReturn(Optional.of(IntegrationKind.GITHUB));
        when(connectionService.rotateBearerToken(eq(7L), eq(IntegrationKind.GITHUB), any(BearerToken.class), isNull()))
                .thenReturn(Optional.of(new BearerTokenReplacement(connection, true)));
        WorkspaceDTO replaced = mock(WorkspaceDTO.class);
        when(workspaceQueries.findWorkspaceDTO(7L, "acme")).thenReturn(Optional.of(replaced));

        assertThat(service.replaceToken(7L, "acme", "ghp-new")).isSameAs(replaced);

        // The audit says what the write reported, not what an earlier look at the row suggested.
        ArgumentCaptor<ConfigAuditEntry> audited = ArgumentCaptor.forClass(ConfigAuditEntry.class);
        verify(configAudit).record(audited.capture());
        assertThat(audited.getValue().before()).isEqualTo(new PatWorkspaceService.TokenSnapshot(true, "GITHUB", null));
        assertThat(audited.getValue().after())
                .isEqualTo(
                        new PatWorkspaceService.TokenSnapshot(true, "GITHUB", Instant.parse("2026-09-05T08:00:00Z")));
        verify(connectionService, never()).findActiveBearerToken(any(Long.class), any());
        // The reply is the workspace as this transaction left it, read before the commit.
        InOrder order = inOrder(configAudit, workspaceQueries, transactionManager);
        order.verify(configAudit).record(any());
        order.verify(workspaceQueries).findWorkspaceDTO(7L, "acme");
        order.verify(transactionManager).commit(any());
    }

    @Test
    void shouldRefuseATokenForAWorkspaceWithoutASourceControlConnection() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(workspaceQueries.holdsSlug(8L, "chat-only")).thenReturn(true);
        when(connectionService.findActiveProviderKind(8L)).thenReturn(Optional.of(IntegrationKind.SLACK));

        assertThatThrownBy(() -> service.replaceToken(8L, "chat-only", "ghp-new"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "This workspace has no connection to GitHub or GitLab. Connect one before you replace its token.");

        verify(connectionService, never()).rotateBearerToken(any(Long.class), any(), any(), any());
        verifyNoInteractions(configAudit);
        verify(transactionManager).rollback(any());
    }

    /**
     * The request names the workspace by ID and slug. If the workspace is gone, or its slug now names another one, no
     * token is written and nothing is audited.
     */
    @Test
    void shouldRotateNothingWhenTheWorkspaceVanishedOrNoLongerHasItsSlug() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(workspaceQueries.holdsSlug(9L, "reused")).thenReturn(false);

        assertThatThrownBy(() -> service.replaceToken(9L, "reused", "ghp-new"))
                .isInstanceOf(EntityNotFoundException.class);

        verify(connectionService, never()).findActiveProviderKind(any(Long.class));
        verify(connectionService, never()).rotateBearerToken(any(Long.class), any(), any(), any());
        verifyNoInteractions(configAudit);
        verify(transactionManager).rollback(any());
    }

    /** A refused project must leave nothing behind, and must not hold a transaction open while GitLab answers. */
    @Test
    void shouldVerifyTheSelectionBeforeTheCreationTransactionOpens() {
        when(gitLabVerifier.kind()).thenReturn(IntegrationKind.GITLAB);
        doThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "refused"))
                .when(gitLabVerifier)
                .verify(anyString(), any(), anyString(), anyCollection());

        assertThatThrownBy(() -> service.createWorkspace(gitLab(RepositorySelection.SELECTED, List.of(5L))))
                .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(transactionManager, workspaceCreation, connectionService, eventPublisher);
    }

    @Test
    void shouldHandTheVerifiedProjectsToWorkspacesAndProvisionTheGroup() {
        when(gitLabVerifier.kind()).thenReturn(IntegrationKind.GITLAB);
        when(gitLabVerifier.verify("glpat-test", GITLAB, "my-group", Set.of(5L, 6L)))
                .thenReturn(List.of(
                        new RepositoryIdentity(5L, "my-group/five"), new RepositoryIdentity(6L, "my-group/six")));
        when(gitLabVerifier.resolveAccountId("glpat-test", GITLAB, "my-group")).thenReturn(42L);
        when(gitLabWorkspaceInstance.require(GITLAB)).thenReturn(GITLAB);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        signedInWithLink("GITLAB", GITLAB);
        Workspace workspace = TestEntities.workspace(11L, "gitlab-selected");
        when(workspaceCreation.create(any(), anyLong())).thenReturn(new Created(11L, workspace));

        assertThat(service.createWorkspace(gitLab(RepositorySelection.SELECTED, List.of(5L, 6L))))
                .isEqualTo(new Created(11L, workspace));

        ArgumentCaptor<NewWorkspace> created = ArgumentCaptor.forClass(NewWorkspace.class);
        InOrder order =
                inOrder(currentAccountUsers, transactionManager, workspaceCreation, connectionService, eventPublisher);
        order.verify(transactionManager).getTransaction(any());
        order.verify(currentAccountUsers).providerLinks("GITLAB");
        order.verify(workspaceCreation).create(created.capture(), eq(3L));
        order.verify(connectionService)
                .provisionPatConnection(
                        workspace,
                        IntegrationKind.GITLAB,
                        GITLAB,
                        new ConnectionConfig.GitLabConfig(GITLAB, 42L, null, Set.of(), null),
                        "glpat-test",
                        "create-workspace-11");
        order.verify(transactionManager).commit(any());
        // The workspace is announced once it and its connection committed.
        order.verify(eventPublisher).publishEvent(new WorkspaceCreatedEvent(11L, IntegrationKind.GITLAB));
        assertThat(created.getValue())
                .isEqualTo(new NewWorkspace(
                        "gitlab-selected",
                        "gitlab-selected",
                        "my-group",
                        AccountType.ORG,
                        RepositorySelection.SELECTED,
                        List.of(
                                new MonitoredRepository(5L, "my-group/five"),
                                new MonitoredRepository(6L, "my-group/six"))));
    }

    @Test
    void shouldWriteNothingWhenGitLabCannotConfirmAGroup() {
        when(gitLabVerifier.kind()).thenReturn(IntegrationKind.GITLAB);
        when(gitLabVerifier.resolveAccountId("glpat-test", GITLAB, "my-group"))
                .thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(() -> service.createWorkspace(gitLab(null, null)))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(transactionManager, workspaceCreation, connectionService, eventPublisher);
    }

    /** #6184: the request's type made a verified group a personal namespace. */
    @Test
    void shouldStoreAVerifiedGitLabGroupAsAnOrganizationWhateverTheRequestSays() {
        when(gitLabVerifier.kind()).thenReturn(IntegrationKind.GITLAB);
        when(gitLabVerifier.resolveAccountId("glpat-test", GITLAB, "my-group")).thenReturn(42L);
        when(gitLabWorkspaceInstance.require(GITLAB)).thenReturn(GITLAB);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        signedInWithLink("GITLAB", GITLAB);
        Workspace workspace = TestEntities.workspace(13L, "gitlab-group");
        when(workspaceCreation.create(any(), anyLong())).thenReturn(new Created(13L, workspace));

        service.createWorkspace(new CreateWorkspaceRequestDTO(
                "gitlab-group",
                "gitlab-group",
                "my-group",
                AccountType.USER,
                IntegrationKind.GITLAB,
                "glpat-test",
                GITLAB,
                null,
                null));

        ArgumentCaptor<NewWorkspace> created = ArgumentCaptor.forClass(NewWorkspace.class);
        verify(workspaceCreation).create(created.capture(), eq(3L));
        assertThat(created.getValue().accountType()).isEqualTo(AccountType.ORG);
    }

    /** A person's workspace stored as an organization would keep the person's name after their erasure. */
    @ParameterizedTest
    @EnumSource(AccountType.class)
    void shouldStoreTheRequestedTypeOfAGitHubWorkspace(AccountType type) {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        signedInWithLink("GITHUB", "https://github.com");
        Workspace workspace = TestEntities.workspace(14L, "github-type");
        when(workspaceCreation.create(any(), anyLong())).thenReturn(new Created(14L, workspace));

        service.createWorkspace(new CreateWorkspaceRequestDTO(
                "github-type", "github-type", "octocat", type, IntegrationKind.GITHUB, "ghp-test", null, null, null));

        ArgumentCaptor<NewWorkspace> created = ArgumentCaptor.forClass(NewWorkspace.class);
        verify(workspaceCreation).create(created.capture(), eq(3L));
        assertThat(created.getValue().accountType()).isEqualTo(type);
    }

    @Test
    void shouldLeaveAGitHubWorkspaceSelectionToWorkspaces() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        signedInWithLink("GITHUB", "https://github.com");
        Workspace workspace = TestEntities.workspace(12L, "github-pat");
        when(workspaceCreation.create(any(), anyLong())).thenReturn(new Created(12L, workspace));

        service.createWorkspace(request("github-pat", IntegrationKind.GITHUB, null, null));

        ArgumentCaptor<NewWorkspace> created = ArgumentCaptor.forClass(NewWorkspace.class);
        verify(workspaceCreation).create(created.capture(), eq(3L));
        assertThat(created.getValue().selection()).isNull();
        assertThat(created.getValue().repositories()).isEmpty();
        verify(connectionService)
                .provisionPatConnection(
                        workspace,
                        IntegrationKind.GITHUB,
                        "pat",
                        new ConnectionConfig.GitHubPatConfig("my-group", null, Set.of()),
                        "glpat-test",
                        "create-workspace-12");
        verifyNoInteractions(gitLabVerifier, gitLabWorkspaceInstance);
    }

    /** The workspace and its connection commit together: a failed provisioning undoes the monitors too. */
    @Test
    void shouldRollBackTheWorkspaceWhenProvisioningFails() {
        when(gitLabVerifier.kind()).thenReturn(IntegrationKind.GITLAB);
        when(gitLabVerifier.resolveAccountId("glpat-test", GITLAB, "my-group")).thenReturn(42L);
        when(gitLabWorkspaceInstance.require(GITLAB)).thenReturn(GITLAB);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        signedInWithLink("GITLAB", GITLAB);
        Workspace workspace = TestEntities.workspace(13L, "gitlab-failed");
        when(workspaceCreation.create(any(), anyLong())).thenReturn(new Created(13L, workspace));
        doThrow(new IllegalStateException("provisioning failed"))
                .when(connectionService)
                .provisionPatConnection(any(), any(), any(), any(), anyString(), anyString());

        assertThatThrownBy(() -> service.createWorkspace(gitLab(null, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("provisioning failed");

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        verifyNoInteractions(eventPublisher);
    }

    /** The creator proves the provider account through a link before anything is written. */
    @Test
    void shouldCreateNothingWhenTheAccountHasNoGitHubLink() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(currentAccountUsers.providerLinks("GITHUB")).thenReturn(List.of());

        assertThatThrownBy(() -> service.createWorkspace(request("no-link", IntegrationKind.GITHUB, null, null)))
                .isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaceCreation, connectionService, eventPublisher);
        verify(transactionManager).rollback(any());
    }

    /** Two links on the instance leave the owner ambiguous, so neither one creates the workspace. */
    @Test
    void shouldCreateNothingWhenTheAccountHasTwoGitLabLinksOnTheInstance() {
        when(gitLabVerifier.kind()).thenReturn(IntegrationKind.GITLAB);
        when(gitLabVerifier.resolveAccountId("glpat-test", GITLAB, "my-group")).thenReturn(42L);
        when(gitLabWorkspaceInstance.require(GITLAB)).thenReturn(GITLAB);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(currentAccountUsers.providerLinks("GITLAB")).thenReturn(List.of(GITLAB, GITLAB));

        assertThatThrownBy(() -> service.createWorkspace(gitLab(null, null)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verifyNoInteractions(workspaceCreation, connectionService, eventPublisher);
        verify(transactionManager).rollback(any());
    }

    private static CreateWorkspaceRequestDTO gitLab(
            @Nullable RepositorySelection selection, @Nullable List<Long> projectIds) {
        String slug = selection == RepositorySelection.SELECTED ? "gitlab-selected" : "gitlab-failed";
        return request(slug, IntegrationKind.GITLAB, selection, projectIds);
    }

    private static CreateWorkspaceRequestDTO request(
            String slug,
            IntegrationKind kind,
            @Nullable RepositorySelection selection,
            @Nullable List<Long> projectIds) {
        return new CreateWorkspaceRequestDTO(
                slug,
                slug,
                "my-group",
                AccountType.ORG,
                kind,
                "glpat-test",
                kind == IntegrationKind.GITLAB ? GITLAB : null,
                selection,
                projectIds);
    }
}
