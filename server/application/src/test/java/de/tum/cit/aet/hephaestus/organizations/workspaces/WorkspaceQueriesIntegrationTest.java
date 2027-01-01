package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceQueriesIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WorkspaceSummaryQuery queries;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldFindOnlyTheRequestedWorkspaceWhenItsSlugIsActive() {
        var owner = persistUser("query-owner");
        var requested = createWorkspace("query-requested", "Requested", "query-requested", AccountType.ORG, owner);
        createWorkspace("query-other", "Other", "query-other", AccountType.ORG, owner);

        assertThat(queries.findActiveIdBySlug(requested.getWorkspaceSlug())).contains(requested.getId());
        assertThat(queries.findActiveIdBySlug("query-missing")).isEmpty();
        assertThat(queries.findState(requested.getId()))
                .contains(new WorkspaceSummaryQuery.WorkspaceState(
                        requested.getId(), requested.getWorkspaceSlug(), "ACTIVE", true));
    }

    @ParameterizedTest
    @EnumSource(
            value = Workspace.WorkspaceStatus.class,
            names = {"SUSPENDED", "PURGED"})
    void shouldHideTheWorkspaceWhenItsStatusIsInactive(Workspace.WorkspaceStatus status) {
        var owner = persistUser("inactive-query-owner");
        var workspace = createWorkspace("inactive-query", "Inactive", "inactive-query", AccountType.ORG, owner);
        WorkspaceStatusFixture.withStatus(workspace, status);
        workspaceRepository.saveAndFlush(workspace);

        assertThat(queries.findActiveIdBySlug(workspace.getWorkspaceSlug())).isEmpty();
        assertThat(queries.findState(workspace.getId()))
                .contains(new WorkspaceSummaryQuery.WorkspaceState(
                        workspace.getId(), workspace.getWorkspaceSlug(), status.name(), false));
    }

    @Test
    void shouldReportTheStoredStatusWhenTheTransactionHoldsAnOlderCopyOfTheWorkspace() {
        var owner = persistUser("fresh-query-owner");
        var workspace = createWorkspace("fresh-query", "Fresh", "fresh-query", AccountType.ORG, owner);

        transactions.executeWithoutResult(transaction -> {
            var held = workspaceRepository.findById(workspace.getId()).orElseThrow();
            jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", held.getId());

            assertThat(held.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
            assertThat(queries.findState(held.getId()))
                    .contains(new WorkspaceSummaryQuery.WorkspaceState(
                            held.getId(), held.getWorkspaceSlug(), "SUSPENDED", false));
        });
    }

    @Test
    void shouldLockWithTheStoredStatusWhenAnotherTransactionSuspendedTheWorkspaceAfterItWasRead() {
        var owner = persistUser("stale-lock-owner");
        var workspace = createWorkspace("stale-lock", "Stale", "stale-lock", AccountType.ORG, owner);
        var suspended = new WorkspaceSummaryQuery.WorkspaceState(
                workspace.getId(), workspace.getWorkspaceSlug(), "SUSPENDED", false);

        transactions.executeWithoutResult(transaction -> {
            var held = workspaceRepository.findById(workspace.getId()).orElseThrow();
            CompletableFuture.runAsync(
                            OrganizationJobs.capture(() -> lifecycle.suspendWorkspace(workspace.getWorkspaceSlug())))
                    .join();

            assertThat(held.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
            assertThat(queries.findStateForUpdate(workspace.getId())).contains(suspended);
            assertThat(workspaces.find(workspace.getId()).orElseThrow().state())
                    .isEqualTo(WorkspaceFacts.State.SUSPENDED);
            assertThat(queries.findTeamStateForUpdate(workspace.getWorkspaceSlug()))
                    .contains(suspended);
        });
    }

    @Test
    void shouldRequireATransactionWhenWorkspaceStateIsLocked() {
        var owner = persistUser("locked-query-owner");
        var workspace = createWorkspace("locked-query", "Locked", "locked-query", AccountType.ORG, owner);

        assertThatThrownBy(() -> queries.findStateForUpdate(workspace.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        var state = transactions.execute(transaction -> queries.findStateForUpdate(workspace.getId()));
        assertThat(state).isEqualTo(queries.findState(workspace.getId()));
    }
}
