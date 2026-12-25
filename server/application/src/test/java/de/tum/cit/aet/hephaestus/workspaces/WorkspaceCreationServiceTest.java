package de.tum.cit.aet.hephaestus.workspaces;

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
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Attachment;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Confirmed;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Repository;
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
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class WorkspaceCreationServiceTest extends BaseUnitTest {

    private static final String TOKEN = "glpat-test";
    private static final String GITLAB = "https://gitlab.example.com";

    /** Connects the confirmed account. */
    private static final Attachment CONNECTION = mock(Attachment.class);

    private static final Confirmed CONFIRMED = new Confirmed(
            GITLAB,
            "my-group",
            AccountType.ORG,
            RepositorySelection.SELECTED,
            List.of(new Repository(5L, "my-group/five"), new Repository(6L, "my-group/six")),
            CONNECTION);

    @Mock
    private WorkspaceService workspaces;

    @Mock
    private FirstSource source;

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
        service = new WorkspaceCreationService(workspaces, source, copies, removals, roles, transactionManager);
        AccountPrincipal principal = () -> 3L;
        SecurityContextHolder.getContext().setAuthentication(new PreAuthenticatedAuthenticationToken(principal, null));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldConfirmTheSourceFirstAndThenCreateAndAttachInOneTransaction() {
        when(source.confirm(new FirstSource.Request(
                        IntegrationKind.GITLAB, "my-group", null, GITLAB, TOKEN, Set.of(5L, 6L))))
                .thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(true);
        Workspace workspace = TestEntities.workspace(11L, "first-source");
        when(workspaces.createWithSource("first-source", "First source", CONFIRMED, 3L))
                .thenReturn(workspace);

        assertThat(service.create(request(RepositorySelection.SELECTED, List.of(5L, 6L)), false))
                .isSameAs(workspace);

        InOrder order = inOrder(source, transactionManager, copies, removals, workspaces, CONNECTION);
        order.verify(source).requireLinkedPerson(IntegrationKind.GITLAB, GITLAB);
        order.verify(source).confirm(any());
        order.verify(transactionManager).getTransaction(any());
        // The copy fence comes before every row, as an erasure takes it.
        order.verify(copies).holdForCapture();
        order.verify(removals).holdForAccount(3L, Removals.AccountWrite.CONTENT);
        order.verify(workspaces).createWithSource("first-source", "First source", CONFIRMED, 3L);
        order.verify(CONNECTION).attach(11L);
        order.verify(transactionManager).commit(any());
    }

    @Test
    void shouldSendTheTokenNowhereForAPersonWithoutALink() {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT))
                .when(source)
                .requireLinkedPerson(IntegrationKind.GITLAB, GITLAB);

        assertThatThrownBy(() -> service.create(request(null, null), false))
                .isInstanceOf(ResponseStatusException.class);

        verify(source, never()).confirm(any());
        verifyNoInteractions(transactionManager, workspaces);
    }

    @Test
    void shouldOpenNoTransactionWhenTheToolRefuses() {
        when(source.confirm(any())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(() -> service.create(request(null, null), false))
                .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(transactionManager, copies, removals, workspaces);
        verifyNoInteractions(CONNECTION);
    }

    @Test
    void shouldRollBackTheWorkspaceWhenTheSourceCannotConnect() {
        when(source.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(workspaces.createWithSource(anyString(), anyString(), any(), anyLong()))
                .thenReturn(TestEntities.workspace(13L, "first-source"));
        doThrow(new IllegalStateException("not connected")).when(CONNECTION).attach(anyLong());

        assertThatThrownBy(() -> service.create(request(null, null), false))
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

        assertThatThrownBy(() -> service.create(request(null, null), false))
                .isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaces);
        verify(transactionManager).rollback(any());
    }

    @Test
    void shouldCreateNothingWhenTheInstanceAdminLosesTheRoleWhileTheToolAnswers() {
        when(source.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(roles.hold(3L)).thenReturn(HeldRole.USER);

        assertThatThrownBy(() -> service.create(request(null, null), true))
                .isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaces);
        verifyNoInteractions(CONNECTION);
        verify(transactionManager).rollback(any());
    }

    @Test
    void shouldCreateForTheInstanceAdminWhoKeepsTheRole() {
        when(source.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(roles.hold(3L)).thenReturn(HeldRole.INSTANCE_ADMIN);
        Workspace workspace = TestEntities.workspace(11L, "first-source");
        when(workspaces.createWithSource("first-source", "First source", CONFIRMED, 3L))
                .thenReturn(workspace);

        assertThat(service.create(request(null, null), true)).isSameAs(workspace);

        verify(CONNECTION).attach(11L);
    }

    @Test
    void shouldAskNoToolWhenTheSelectionContradictsItself() {
        assertThatThrownBy(() -> service.create(request(RepositorySelection.ALL, List.of(5L)), false))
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
        assertThatThrownBy(() -> service.create(request, false))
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

        assertThatThrownBy(() -> service.create(request(42L, null, null), false))
                .isInstanceOf(ResponseStatusException.class);

        verify(source).confirm(new FirstSource.Request(IntegrationKind.GITLAB, "my-group", 42L, GITLAB, TOKEN, null));
    }

    /** The request can reach a log line or an exception. */
    @Test
    void shouldNotPrintTheToken() {
        assertThat(new FirstSource.Request(IntegrationKind.GITLAB, "my-group", null, GITLAB, TOKEN, null))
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
