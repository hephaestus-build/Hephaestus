package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.NoSuchElementException;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The workspace boundary keeps record edits local and commits only the owned command's rows. */
class WorkspacePortsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WorkspaceProviderAccounts providerAccounts;

    @Autowired
    WorkspaceRoots roots;

    @Autowired
    WorkspaceRepositoryMonitors monitors;

    @Autowired
    RepositoryMonitorCommands monitorCommands;

    @Autowired
    RepositoryToMonitorRepository monitorRows;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    OrganizationRepository organizations;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    WorkspaceMemberships members;

    @Autowired
    MembershipRepository memberships;

    @Test
    void shouldKeepActiveAndRetainedContributorChoicesScopedAndTransactional() {
        var own = data.scenario();
        var other = data.scenario();
        long ownAccount = Objects.requireNonNull(own.account().getId());
        long otherAccount = Objects.requireNonNull(other.account().getId());
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            members.setContributorHidden(own.workspace().getId(), ownAccount, true);
            status.setRollbackOnly();
        });
        assertThat(memberships.findByWorkspace_IdAndId_AccountId(own.workspace().getId(), ownAccount))
                .hasValueSatisfying(member -> {
                    assertThat(member.isHidden()).isFalse();
                    assertThat(member.getLeftAt()).isNull();
                    assertThat(member.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
                });
        transaction.executeWithoutResult(
                status -> members.setContributorHidden(own.workspace().getId(), otherAccount, true));
        var retained = memberships
                .findByWorkspace_IdAndId_AccountId(own.workspace().getId(), otherAccount)
                .orElseThrow();
        assertThat(retained.isHidden()).isTrue();
        assertThat(retained.getLeftAt()).isNotNull();
        assertThat(retained.isNeverJoined()).isTrue();
        assertThat(retained.getLastLeftAt())
                .as("a contributor who never joined left nothing")
                .isNull();
        assertThat(members.hasMembership(own.workspace().getId(), otherAccount)).isFalse();
        assertThat(retained.getRole()).isEqualTo(Membership.WorkspaceRole.MEMBER);
        assertThat(members.activeRole(own.workspace().getId(), otherAccount)).isEmpty();
        var leftAt = retained.getLeftAt();
        transaction.executeWithoutResult(
                status -> members.setContributorHidden(own.workspace().getId(), otherAccount, false));
        assertThat(memberships.findByWorkspace_IdAndId_AccountId(own.workspace().getId(), otherAccount))
                .hasValueSatisfying(member -> {
                    assertThat(member.isHidden()).isFalse();
                    assertThat(member.getLeftAt()).isEqualTo(leftAt);
                });
        assertThat(memberships.findByWorkspace_IdAndId_AccountId(
                        other.workspace().getId(), otherAccount))
                .hasValueSatisfying(member -> {
                    assertThat(member.isHidden()).isFalse();
                    assertThat(member.getLeftAt()).isNull();
                    assertThat(member.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
                });
    }

    @Test
    void shouldChangeTheTenantRootOnlyInsideTheCallersTransaction() {
        var own = data.scenario().workspace().getId();
        var other = data.scenario().workspace().getId();
        assertThatThrownBy(() -> roots.renameAccount(own, "renamed-account"))
                .isInstanceOf(IllegalTransactionStateException.class);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            roots.renameAccount(own, "renamed-account");
            roots.selectRepositories(own, RepositorySelection.ALL);
        });
        assertThat(column(own, "account_login")).isEqualTo("renamed-account");
        assertThat(column(own, "repository_selection")).isEqualTo("ALL");
        assertThat(column(other, "account_login")).isNotEqualTo("renamed-account");
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            roots.renameAccount(own, "rolled-back");
            status.setRollbackOnly();
        });
        assertThat(column(own, "account_login")).isEqualTo("renamed-account");
    }

    @Test
    void shouldRenameOnlyAMonitorOfTheNamedWorkspace() {
        var own = data.scenario().workspace();
        var other = data.scenario().workspace().getId();
        var monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner("acme/" + own.getId());
        monitor.setNativeId(own.getId() + 900_000L);
        monitor.setWorkspace(own);
        long monitorId = monitorRows.save(monitor).getId();
        var transaction = new TransactionTemplate(transactions);

        assertThatThrownBy(() -> transaction.executeWithoutResult(
                        status -> monitorCommands.rename(other, monitorId, "acme/stolen")))
                .isInstanceOf(NoSuchElementException.class);
        transaction.executeWithoutResult(status -> monitorCommands.rename(own.getId(), monitorId, "acme/renamed"));

        assertThat(monitors.monitors(own.getId()))
                .extracting(RepositoryToMonitor::getNameWithOwner)
                .containsExactly("acme/renamed");
        assertThat(monitors.monitors(other)).isEmpty();
    }

    @Test
    void shouldAddRemoveAndClearOnlyTheNamedWorkspacesMonitors() {
        var own = data.scenario().workspace().getId();
        var other = data.scenario().workspace().getId();
        var transaction = new TransactionTemplate(transactions);
        long first = Objects.requireNonNull(
                        transaction.execute(status -> monitorCommands.add(own, "acme/first-" + own, own + 910_000L)))
                .getId();
        long kept = Objects.requireNonNull(transaction.execute(
                        status -> monitorCommands.add(other, "acme/kept-" + other, other + 920_000L)))
                .getId();
        transaction.executeWithoutResult(status -> monitorCommands.add(own, "acme/second-" + own, own + 930_000L));

        transaction.executeWithoutResult(status -> monitorCommands.remove(other, first));
        assertThat(monitors.monitors(own)).hasSize(2);
        transaction.executeWithoutResult(status -> monitorCommands.remove(own, first));
        assertThat(monitors.monitors(own))
                .extracting(RepositoryToMonitor::getNameWithOwner)
                .containsExactly("acme/second-" + own);
        transaction.executeWithoutResult(status -> monitorCommands.clear(own));

        assertThat(monitors.monitors(own)).isEmpty();
        assertThat(monitors.monitors(other))
                .extracting(RepositoryToMonitor::getId)
                .containsExactly(kept);
    }

    @Test
    void shouldStoreAndReleaseTheOrganizationLink() {
        var own = data.scenario().workspace().getId();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var organization = new Organization();
        organization.setNativeId(own + 940_000L);
        organization.setLogin("org-" + own);
        organization.setProviderId(Objects.requireNonNull(provider.getId()));
        long organizationId = organizations.save(organization).getId();
        var transaction = new TransactionTemplate(transactions);

        transaction.executeWithoutResult(status -> roots.linkOrganization(own, organizationId));
        assertThat(providerAccounts.bindsOrganization(own, organizationId)).isTrue();
        transaction.executeWithoutResult(status -> roots.unlinkOrganization(own));

        assertThat(providerAccounts.organizationBound(organizationId)).isFalse();
    }

    private String column(long workspaceId, String column) {
        return jdbc.sql("SELECT " + column + " FROM workspace WHERE id = :workspace")
                .param("workspace", workspaceId)
                .query(String.class)
                .single();
    }
}
