package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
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

    private static final Confirmed CONFIRMED = new Confirmed(
            GITLAB,
            "my-group",
            42L,
            AccountType.ORG,
            RepositorySelection.SELECTED,
            List.of(new Repository(5L, "my-group/five"), new Repository(6L, "my-group/six")));

    @Mock
    private WorkspaceService workspaces;

    @Mock
    private FirstSource gitHub;

    @Mock
    private FirstSource gitLab;

    @Mock
    private PersonDataCopyFence copies;

    @Mock
    private PersonDataWriteFence people;

    @Mock
    private AccountRoleHold roles;

    @Mock
    private PlatformTransactionManager transactionManager;

    private WorkspaceCreationService service;

    @BeforeEach
    void setUp() {
        service = new WorkspaceCreationService(
                workspaces, List.of(gitHub, gitLab), copies, people, roles, transactionManager);
        AccountPrincipal principal = () -> 3L;
        SecurityContextHolder.getContext().setAuthentication(new PreAuthenticatedAuthenticationToken(principal, null));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void bothTools() {
        when(gitHub.kind()).thenReturn(IntegrationKind.GITHUB);
        when(gitLab.kind()).thenReturn(IntegrationKind.GITLAB);
    }

    @Test
    void shouldConfirmTheSourceFirstAndThenCreateAndAttachInOneTransaction() {
        bothTools();
        when(gitLab.confirm(new FirstSource.Request("my-group", null, GITLAB, TOKEN, Set.of(5L, 6L))))
                .thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(people.holdForAccountWrite(3L)).thenReturn(true);
        Workspace workspace = TestEntities.workspace(11L, "first-source");
        when(workspaces.createWithSource("first-source", "First source", CONFIRMED, 3L))
                .thenReturn(workspace);

        assertThat(service.create(request(RepositorySelection.SELECTED, List.of(5L, 6L)), false))
                .isSameAs(workspace);

        InOrder order = inOrder(gitLab, transactionManager, copies, people, workspaces);
        order.verify(gitLab).requireLinkedPerson(GITLAB);
        order.verify(gitLab).confirm(any());
        order.verify(transactionManager).getTransaction(any());
        // The copy fence comes before every row, as an erasure takes it.
        order.verify(copies).holdForCapture();
        order.verify(people).holdForAccountWrite(3L);
        order.verify(workspaces).createWithSource("first-source", "First source", CONFIRMED, 3L);
        order.verify(gitLab).attach(11L, CONFIRMED, TOKEN);
        order.verify(transactionManager).commit(any());
        verify(gitHub, never()).confirm(any());
    }

    @Test
    void shouldSendTheTokenNowhereForAPersonWithoutALink() {
        bothTools();
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(gitLab).requireLinkedPerson(GITLAB);

        assertThatThrownBy(() -> service.create(request(null, null), false))
                .isInstanceOf(ResponseStatusException.class);

        verify(gitLab, never()).confirm(any());
        verifyNoInteractions(transactionManager, workspaces);
    }

    @Test
    void shouldOpenNoTransactionWhenTheToolRefuses() {
        bothTools();
        when(gitLab.confirm(any())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(() -> service.create(request(null, null), false))
                .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(transactionManager, copies, people, workspaces);
        verify(gitLab, never()).attach(anyLong(), any(), anyString());
    }

    @Test
    void shouldRollBackTheWorkspaceWhenTheSourceCannotConnect() {
        bothTools();
        when(gitLab.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(people.holdForAccountWrite(3L)).thenReturn(true);
        when(workspaces.createWithSource(anyString(), anyString(), any(), anyLong()))
                .thenReturn(TestEntities.workspace(13L, "first-source"));
        doThrow(new IllegalStateException("not connected")).when(gitLab).attach(anyLong(), any(), anyString());

        assertThatThrownBy(() -> service.create(request(null, null), false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("not connected");

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void shouldCreateNothingWhenTheAccountEndsWhileTheToolAnswers() {
        bothTools();
        when(gitLab.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(people.holdForAccountWrite(3L)).thenReturn(false);

        assertThatThrownBy(() -> service.create(request(null, null), false))
                .isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaces);
        verify(transactionManager).rollback(any());
    }

    @Test
    void shouldCreateNothingWhenTheInstanceAdminLosesTheRoleWhileTheToolAnswers() {
        bothTools();
        when(gitLab.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(people.holdForAccountWrite(3L)).thenReturn(true);
        when(roles.hold(3L)).thenReturn(HeldRole.USER);

        assertThatThrownBy(() -> service.create(request(null, null), true))
                .isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaces);
        verify(gitLab, never()).attach(anyLong(), any(), anyString());
        verify(transactionManager).rollback(any());
    }

    @Test
    void shouldCreateForTheInstanceAdminWhoKeepsTheRole() {
        bothTools();
        when(gitLab.confirm(any())).thenReturn(CONFIRMED);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(people.holdForAccountWrite(3L)).thenReturn(true);
        when(roles.hold(3L)).thenReturn(HeldRole.INSTANCE_ADMIN);
        Workspace workspace = TestEntities.workspace(11L, "first-source");
        when(workspaces.createWithSource("first-source", "First source", CONFIRMED, 3L))
                .thenReturn(workspace);

        assertThat(service.create(request(null, null), true)).isSameAs(workspace);

        verify(gitLab).attach(11L, CONFIRMED, TOKEN);
    }

    @Test
    void shouldAskNoToolWhenTheSelectionContradictsItself() {
        assertThatThrownBy(() -> service.create(request(RepositorySelection.ALL, List.of(5L)), false))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        verifyNoInteractions(gitHub, gitLab, transactionManager);
    }

    @Test
    void shouldAskNoToolWhenItDoesNotFindAnAccountByItsId() {
        bothTools();
        when(gitLab.findsAccountById()).thenReturn(false);

        assertThatThrownBy(() -> service.create(request(42L, null, null), false))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        verify(gitLab, never()).requireLinkedPerson(any());
        verify(gitLab, never()).confirm(any());
        verifyNoInteractions(transactionManager, workspaces);
    }

    @Test
    void shouldHandTheAccountIdToAToolThatFindsAccountsByIt() {
        bothTools();
        when(gitLab.findsAccountById()).thenReturn(true);
        when(gitLab.confirm(any())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(() -> service.create(request(42L, null, null), false))
                .isInstanceOf(ResponseStatusException.class);

        verify(gitLab).confirm(new FirstSource.Request("my-group", 42L, GITLAB, TOKEN, null));
    }

    /** The request can reach a log line or an exception. */
    @Test
    void shouldNotPrintTheToken() {
        assertThat(new FirstSource.Request("my-group", null, GITLAB, TOKEN, null))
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
