package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceProvidersDTO.AvailableWorkspaceProviderDTO;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceTokens.Attachment;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceTokens.Confirmed;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.adapter.NewWorkspacesAdapter;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class WorkspaceCreationServiceTest extends BaseUnitTest {

    private static final String TOKEN = "glpat-test";
    private static final String GITLAB = "https://gitlab.example.com";

    /** Connects the confirmed account. */
    private static final Attachment CONNECTION = mock(Attachment.class);

    private static final List<SelectedRepository> PROJECTS =
            List.of(new SelectedRepository(5L, "my-group/five"), new SelectedRepository(6L, "my-group/six"));

    private static final Confirmed CONFIRMED = new Confirmed(
            GITLAB,
            "my-group",
            AccountType.ORG,
            new WorkspaceTokens.Choice(RepositorySelection.SELECTED, PROJECTS),
            CONNECTION);

    @Mock
    private WorkspaceService workspaces;

    @Mock
    private WorkspaceTokens source;

    @Mock
    private ConnectedRepositories followed;

    @Mock
    private PersonDataCopyFence copies;

    @Mock
    private Removals removals;

    @Mock
    private AccountRoleHold roles;

    @Mock
    private PlatformTransactionManager transactionManager;

    private WorkspaceCreationService service;

    @BeforeEach
    void setUp() {
        reset(CONNECTION);
        lenient().when(source.canStartWorkspace(IntegrationKind.GITLAB)).thenReturn(true);
        lenient().when(source.choosesRepositories(IntegrationKind.GITLAB)).thenReturn(true);
        service = service(WorkspaceProperties.CreationPolicy.SELF_SERVICE);
        AccountPrincipal principal = () -> 3L;
        SecurityContextHolder.getContext().setAuthentication(new PreAuthenticatedAuthenticationToken(principal, null));
    }

    private WorkspaceCreationService service(WorkspaceProperties.CreationPolicy policy) {
        var creation = new NewWorkspacesAdapter(workspaces, new WorkspaceProperties(policy), mock(), removals, roles);
        return new WorkspaceCreationService(
                creation, source, copies, followed, new WorkspaceProperties(policy), transactionManager);
    }

    @ParameterizedTest
    @EnumSource(WorkspaceProperties.CreationPolicy.class)
    void shouldNameTheAvailableToolsAndWhoMayCreateAWorkspace(WorkspaceProperties.CreationPolicy policy) {
        var gitlab = new AvailableWorkspaceProviderDTO(IntegrationKind.GITLAB, GITLAB);
        when(source.available()).thenReturn(List.of(gitlab));

        assertThat(service(policy).providers()).isEqualTo(new WorkspaceProvidersDTO(List.of(gitlab), policy));
    }

    @Test
    void shouldCreateForTheCallerWithoutAnyProviderOperation() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.RECORD)).thenReturn(true);
        when(workspaces.createForAccount("design", "Design", null, null, 3L))
                .thenReturn(TestEntities.workspace(11L, "design"));
        assertThat(service.createWithoutSource(new CreateWorkspaceWithoutSourceRequestDTO("design", "Design")))
                .isEqualTo(11L);
        InOrder order = inOrder(copies, removals, workspaces);
        order.verify(copies).holdForCapture();
        order.verify(removals).holdForAccount(3L, Removals.AccountWrite.RECORD);
        order.verify(workspaces).createForAccount("design", "Design", null, null, 3L);
        verifyNoInteractions(source, followed);
    }

    @Test
    void shouldRecheckAdminOnlyWithoutASource() {
        service = service(WorkspaceProperties.CreationPolicy.ADMIN_ONLY);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.RECORD)).thenReturn(true);
        when(roles.hold(3L)).thenReturn(HeldRole.USER);
        assertThatThrownBy(() ->
                        service.createWithoutSource(new CreateWorkspaceWithoutSourceRequestDTO("design", "Design")))
                .isInstanceOf(AccessForbiddenException.class);
        verifyNoInteractions(source, followed, workspaces);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRefuseAnAmbientTransactionBeforeAskingTheTool() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.create(request(null, null)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining(TOKEN);
            verifyNoInteractions(source, workspaces, transactionManager);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void shouldConfirmTheSourceFirstAndThenCreateAndAttachInOneTransaction() {
        when(CONNECTION.attach(11L)).thenReturn(31L);
        when(source.confirm(new WorkspaceTokens.Request(
                        IntegrationKind.GITLAB, "my-group", null, GITLAB, TOKEN, Set.of(5L, 6L))))
                .thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(true);
        Workspace workspace = TestEntities.workspace(11L, "first-source");
        when(workspaces.createForAccount("first-source", "First source", "my-group", AccountType.ORG, 3L))
                .thenReturn(workspace);

        assertThat(service.create(request(RepositorySelection.SELECTED, List.of(5L, 6L))))
                .isEqualTo(workspace.getId());

        InOrder order = inOrder(source, transactionManager, copies, removals, workspaces, followed, CONNECTION);
        order.verify(source).requireLinkedPerson(IntegrationKind.GITLAB, GITLAB);
        order.verify(source).confirm(any());
        order.verify(transactionManager).getTransaction(any());
        // The copy fence comes before every row, as an erasure takes it.
        order.verify(copies).holdForCapture();
        order.verify(removals).holdForAccount(3L, Removals.AccountWrite.CONTENT);
        order.verify(workspaces).createForAccount("first-source", "First source", "my-group", AccountType.ORG, 3L);
        order.verify(CONNECTION).attach(11L);
        order.verify(followed).followFirst(11L, 31L, RepositorySelection.SELECTED, PROJECTS);
        order.verify(transactionManager).commit(any());
    }

    @Test
    void shouldSendTheTokenNowhereForAPersonWithoutALink() {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT))
                .when(source)
                .requireLinkedPerson(IntegrationKind.GITLAB, GITLAB);

        assertThatThrownBy(() -> service.create(request(null, null))).isInstanceOf(ResponseStatusException.class);

        verify(source, never()).confirm(any());
        verifyNoInteractions(transactionManager, workspaces);
    }

    @Test
    void shouldOpenNoTransactionWhenTheToolRefuses() {
        when(source.confirm(any())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(() -> service.create(request(null, null))).isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(transactionManager, copies, removals, workspaces);
        verifyNoInteractions(CONNECTION);
    }

    @Test
    void shouldRollBackTheWorkspaceWhenTheSourceCannotConnect() {
        when(source.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(workspaces.createForAccount(anyString(), anyString(), anyString(), any(), anyLong()))
                .thenReturn(TestEntities.workspace(13L, "first-source"));
        doThrow(new IllegalStateException("not connected")).when(CONNECTION).attach(anyLong());

        assertThatThrownBy(() -> service.create(request(null, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("not connected");

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void shouldCreateNothingWhenTheAccountEndsWhileTheToolAnswers() {
        when(source.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(false);

        assertThatThrownBy(() -> service.create(request(null, null))).isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaces);
        verify(transactionManager).rollback(any());
    }

    @Test
    void shouldCreateNothingWhenTheInstanceAdminLosesTheRoleWhileTheToolAnswers() {
        when(source.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(true);
        service = service(WorkspaceProperties.CreationPolicy.ADMIN_ONLY);
        when(roles.hold(3L)).thenReturn(HeldRole.USER);

        assertThatThrownBy(() -> service.create(request(null, null))).isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaces);
        verifyNoInteractions(CONNECTION);
        verify(transactionManager).rollback(any());
    }

    @Test
    void shouldCreateForTheInstanceAdminWhoKeepsTheRole() {
        when(source.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(true);
        service = service(WorkspaceProperties.CreationPolicy.ADMIN_ONLY);
        when(roles.hold(3L)).thenReturn(HeldRole.INSTANCE_ADMIN);
        Workspace workspace = TestEntities.workspace(11L, "first-source");
        when(workspaces.createForAccount("first-source", "First source", "my-group", AccountType.ORG, 3L))
                .thenReturn(workspace);

        assertThat(service.create(request(null, null))).isEqualTo(workspace.getId());

        InOrder order = inOrder(copies, removals, roles, workspaces, CONNECTION);
        order.verify(copies).holdForCapture();
        order.verify(removals).holdForAccount(3L, Removals.AccountWrite.CONTENT);
        order.verify(roles).hold(3L);
        order.verify(workspaces).createForAccount("first-source", "First source", "my-group", AccountType.ORG, 3L);
        order.verify(CONNECTION).attach(11L);
    }

    @Test
    void shouldAskNoToolWhenTheSelectionContradictsItself() {
        assertThatThrownBy(() -> service.create(request(RepositorySelection.ALL, List.of(5L))))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        verifyNoInteractions(source, transactionManager);
    }

    @Test
    void shouldRefuseAToolThatCannotStartAWorkspace() {
        when(source.canStartWorkspace(IntegrationKind.GITLAB)).thenReturn(false);

        assertRefused(request(null, null), "A new workspace cannot start with GitLab.");
    }

    @ParameterizedTest
    @EnumSource(RepositorySelection.class)
    void shouldRefuseAChoiceOfProjectsForAToolThatHasNone(RepositorySelection selection) {
        when(source.choosesRepositories(IntegrationKind.GITLAB)).thenReturn(false);

        assertRefused(
                request(selection, selection == RepositorySelection.SELECTED ? List.of(5L) : null),
                "A new GitLab workspace does not choose its projects.");
    }

    @Test
    void shouldAskNoToolWhenItDoesNotFindAnAccountByItsId() {
        when(source.findsAccountById(IntegrationKind.GITLAB)).thenReturn(false);

        assertRefused(request(42L, null, null), "A new GitLab workspace does not name its account by ID.");
    }

    private void assertRefused(CreateWorkspaceRequestDTO request, String reason) {
        assertThatThrownBy(() -> service.create(request))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(refused.getReason()).isEqualTo(reason);
                });
        verify(source, never()).requireLinkedPerson(any(), any());
        verify(source, never()).confirm(any());
        verifyNoInteractions(transactionManager, workspaces);
    }

    @Test
    void shouldHandTheAccountIdToAToolThatFindsAccountsByIt() {
        when(source.findsAccountById(IntegrationKind.GITLAB)).thenReturn(true);
        when(source.confirm(any())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(() -> service.create(request(42L, null, null))).isInstanceOf(ResponseStatusException.class);

        verify(source)
                .confirm(new WorkspaceTokens.Request(IntegrationKind.GITLAB, "my-group", 42L, GITLAB, TOKEN, null));
    }

    /** The request can reach a log line or an exception. */
    @Test
    void shouldNotPrintTheToken() {
        assertThat(new WorkspaceTokens.Request(IntegrationKind.GITLAB, "my-group", null, GITLAB, TOKEN, null))
                .asString()
                .contains("my-group")
                .doesNotContain(TOKEN);
    }

    private static CreateWorkspaceRequestDTO request(
            @Nullable RepositorySelection selection, @Nullable List<Long> projectIds) {
        return request(null, selection, projectIds);
    }

    private static CreateWorkspaceRequestDTO request(
            @Nullable Long accountId, @Nullable RepositorySelection selection, @Nullable List<Long> projectIds) {
        return new CreateWorkspaceRequestDTO(
                "first-source",
                "First source",
                "my-group",
                accountId,
                IntegrationKind.GITLAB,
                TOKEN,
                GITLAB,
                selection,
                projectIds);
    }
}
