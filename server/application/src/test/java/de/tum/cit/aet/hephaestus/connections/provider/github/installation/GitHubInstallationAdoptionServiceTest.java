package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitHubInstallationDecisionAudit;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.AccountType;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.springframework.transaction.PlatformTransactionManager;

/** The role of the admin counts as it is after GitHub answered. The rows are in {@link GitHubInstallationAdoptionIntegrationTest}. */
class GitHubInstallationAdoptionServiceTest extends BaseUnitTest {
    @Mock
    private GitHubInstallationRepository requests;

    @Mock
    private GitHubInstallations gate;

    @Mock
    private GitHubInstallationReader github;

    @Mock
    private GitHubInstallationBinding binding;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private AccountRoleHold roles;

    @Mock
    private GitHubInstallationDecisionAudit audit;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private GitHubInstallation request;

    @ParameterizedTest
    @EnumSource(value = HeldRole.class, names = "INSTANCE_ADMIN", mode = EnumSource.Mode.EXCLUDE)
    void shouldAdoptNothingWhenTheAccountIsNoInstanceAdminAfterGitHubAnswered(HeldRole role) {
        when(requests.findStatus(5L)).thenReturn(Optional.of(GitHubInstallationStatus.PENDING));
        when(github.read(5L))
                .thenReturn(new GitHubInstallationReader.Installation(
                        5L, 7L, "acme", AccountType.ORGANIZATION, null, RepositorySelection.ALL));
        when(gate.admit(7L, AccountType.ORGANIZATION)).thenReturn(true);
        when(requests.findForUpdate(5L)).thenReturn(Optional.of(request));
        when(request.getStatus()).thenReturn(GitHubInstallationStatus.PENDING);
        when(request.getAccountType()).thenReturn(AccountType.ORGANIZATION);
        when(request.getAccountId()).thenReturn(7L);
        when(binding.adopt(any(), any(), anyLong())).thenReturn(Optional.of(3L));
        when(roles.hold(42L)).thenReturn(role);
        var service = new GitHubInstallationAdoptionService(
                requests, gate, github, binding, workspaces, roles, audit, transactionManager);

        assertThatThrownBy(() -> service.adopt(5L, 42L)).isInstanceOf(AccessForbiddenException.class);

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        verifyNoInteractions(audit);
    }
}
