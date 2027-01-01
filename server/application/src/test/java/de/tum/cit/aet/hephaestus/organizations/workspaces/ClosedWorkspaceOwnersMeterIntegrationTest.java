package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.metrics.WorkspaceMetrics;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Other tests can leave closed workspaces, so each assertion compares with the count before this test's change. */
class ClosedWorkspaceOwnersMeterIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private AccountContactQuery contacts;

    @UnboundEntryPoint
    @Test
    void shouldCountAClosedWorkspaceUntilAnOwnerCanBeTold() {
        ProviderUser owner = persistUser("unreachable-owner");
        Workspace workspace =
                createWorkspace("unreachable-owner", "Unreachable", "unreachable-owner", AccountType.ORG, owner);
        email(owner, false);
        double before = measured();

        change(workspace, Workspace::close);
        assertThat(measured()).as("the only owner has no verified address").isEqualTo(before + 1);

        email(owner, true);
        assertThat(measured()).as("the owner verified an address").isEqualTo(before);
    }

    @UnboundEntryPoint
    @Test
    void shouldNotCountAClosedWorkspaceWhileOneOfItsOwnersCanBeTold() {
        ProviderUser told = persistUser("told-owner");
        Workspace workspace = createWorkspace("told-owner", "Told", "told-owner", AccountType.ORG, told);
        ProviderUser silent = persistUser("silent-owner");
        ensureMembership(workspace, silent, Membership.WorkspaceRole.OWNER);
        email(told, true);
        email(silent, false);
        double before = measured();

        change(workspace, Workspace::close);

        assertThat(measured()).isEqualTo(before);
    }

    @UnboundEntryPoint
    @Test
    void shouldNotCountAClosedWorkspaceWithAnErasureDate() {
        ProviderUser owner = persistUser("decided-owner");
        Workspace workspace = createWorkspace("decided-owner", "Decided", "decided-owner", AccountType.ORG, owner);
        email(owner, false);
        double before = measured();
        change(workspace, Workspace::close);
        assertThat(measured()).isEqualTo(before + 1);

        change(workspace, closed -> closed.scheduleErasure(Instant.now()));

        assertThat(measured()).as("an owner decided").isEqualTo(before);
    }

    private double measured() {
        var registry = new SimpleMeterRegistry();
        var gauges = GaugeFixtures.stored(registry, fixtureSql.first());
        new ClosedWorkspaceOwnersMeter(workspaces, memberships, contacts, gauges);
        gauges.sample();
        return registry.get(WorkspaceMetrics.WORKSPACE_CLOSED_OWNERS_UNREACHABLE)
                .gauge()
                .value();
    }

    private void change(Workspace workspace, Consumer<Workspace> change) {
        var rows = fixtureSql.asCaller(workspaces);
        var stored = rows.findById(workspace.getId()).orElseThrow();
        change.accept(stored);
        rows.save(stored);
    }

    private void email(ProviderUser user, boolean verified) {
        var accounts = fixtureSql.asCaller(accountRepository);
        Account account = accounts.findById(accountId(user)).orElseThrow();
        AccountFixtures.moveTo(account, Account.Status.ACTIVE);
        account.setPrimaryEmail("meter-" + UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(verified ? Instant.now() : null);
        accounts.save(account);
    }
}
