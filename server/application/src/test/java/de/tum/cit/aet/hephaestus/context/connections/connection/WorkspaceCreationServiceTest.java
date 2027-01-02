package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.principal.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.InstanceToolsDTO.InstanceToolDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.adapter.NewWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.util.List;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class WorkspaceCreationServiceTest extends BaseUnitTest {
    private static final CreateWorkspaceRequestDTO REQUEST = new CreateWorkspaceRequestDTO("design", "Design");

    @Mock
    private WorkspaceService workspaces;

    @Mock
    private WorkspaceTokens source;

    @Mock
    private PersonDataCopyFence copies;

    @Mock
    private Removals removals;

    @Mock
    private AccountRoleHold roles;

    @Mock
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void signIn() {
        AccountPrincipal principal = () -> 3L;
        SecurityContextHolder.getContext().setAuthentication(new PreAuthenticatedAuthenticationToken(principal, null));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private WorkspaceCreationService service(WorkspaceProperties.CreationPolicy policy) {
        var creation = new NewWorkspacesAdapter(workspaces, new WorkspaceProperties(policy), mock(), removals, roles);
        return new WorkspaceCreationService(
                creation, source, copies, new WorkspaceProperties(policy), transactionManager);
    }

    @ParameterizedTest
    @EnumSource(WorkspaceProperties.CreationPolicy.class)
    void shouldNameTheAvailableToolsAndWhoMayCreateAWorkspace(WorkspaceProperties.CreationPolicy policy) {
        var gitlab = new InstanceToolDTO(IntegrationKind.GITLAB, "https://gitlab.example.com");
        when(source.available()).thenReturn(List.of(gitlab));

        assertThat(service(policy).tools()).isEqualTo(new InstanceToolsDTO(List.of(gitlab), policy));
    }

    @ParameterizedTest
    @EnumSource(WorkspaceProperties.CreationPolicy.class)
    void shouldCreateForTheCallerWithoutAskingATool(WorkspaceProperties.CreationPolicy policy) {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.RECORD)).thenReturn(true);
        lenient().when(roles.holdOrganizationAdmin(3L)).thenReturn(true);
        when(workspaces.createForAccount("design", "Design", null, null, 3L))
                .thenReturn(TestEntities.workspace(11L, "design"));

        assertThat(service(policy).create(REQUEST)).isEqualTo(11L);

        // The copy fence comes before every row, as an erasure takes it.
        InOrder order = inOrder(copies, removals, workspaces, transactionManager);
        order.verify(copies).holdForCapture();
        order.verify(removals).holdForAccount(3L, Removals.AccountWrite.RECORD);
        order.verify(workspaces).createForAccount("design", "Design", null, null, 3L);
        order.verify(transactionManager).commit(any());
        verifyNoInteractions(source);
    }

    @Test
    void shouldCreateNothingWhenTheAccountEnds() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.RECORD)).thenReturn(false);

        assertThatThrownBy(() ->
                        service(WorkspaceProperties.CreationPolicy.SELF_SERVICE).create(REQUEST))
                .isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaces);
        verify(transactionManager).rollback(any());
    }

    @Test
    void shouldCreateNothingWhenTheOrganizationAdminLosesTheRole() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(removals.holdForAccount(3L, Removals.AccountWrite.RECORD)).thenReturn(true);
        when(roles.holdOrganizationAdmin(3L)).thenReturn(false);

        assertThatThrownBy(() ->
                        service(WorkspaceProperties.CreationPolicy.ADMIN_ONLY).create(REQUEST))
                .isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(workspaces);
        verify(transactionManager).rollback(any());
    }
}
