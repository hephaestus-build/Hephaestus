package de.tum.cit.aet.hephaestus.accounts.audit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.audit.query.ConfigAuditFilter;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

class ConfigAuditProducerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ProviderSyncLocks providerSyncLocks;

    @Autowired
    private ProviderMembers providerMembers;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private MembershipService membershipService;

    @Autowired
    private ConfigAuditEventRepository repository;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private final EntityManager entityManager;

    @Autowired
    ConfigAuditProducerIntegrationTest(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @AfterEach
    void closeRequest() {
        WorkspaceRequest.close();
    }

    @Test
    void shouldStartTheIndexAtTheCursorWhenAPageIsRead(
            @Autowired SqlStatementCounter statements, @Autowired QueryPlans plans) {
        var all = new ConfigAuditFilter(null, null, null, null, null, null, null);
        var start = TimeIdCursor.newestFirst(null);
        var first = PageRequest.of(0, 50);

        long workspace = workspace("audit-plan").getId();

        var ofWorkspace = OrganizationJobs.workspace(workspace)
                .call(() -> statements.measure(
                        () -> repository.findForWorkspace(workspace, all, start.at(), start.id(), first)));
        var ofInstallation = OrganizationJobs.noWorkspace()
                .call(() ->
                        statements.measure(() -> repository.findForInstallation(all, start.at(), start.id(), first)));

        assertThat(OrganizationJobs.workspace(workspace).call(() -> plans.indexScans(ofWorkspace.sql())))
                .anyMatch(scan -> scan.condition().contains("workspace_id = ")
                        && scan.condition().contains("ROW(occurred_at, id) < ROW("));
        assertThat(OrganizationJobs.workspace(workspace).call(() -> plans.indexScans(ofInstallation.sql())))
                .anyMatch(scan -> scan.condition().contains("ROW(occurred_at, id) < ROW("));
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void changingARoleIsRecorded() {
        Workspace workspace = workspace("audit-producer-role");
        ProviderUser member = persistUser("audit-producer-role-member");

        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        membershipService.assignRole(workspace.getId(), accountId(member), Membership.WorkspaceRole.ADMIN);

        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .containsExactly(ConfigAuditAction.UPDATED);
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void revokingAMembershipIsRecorded() {
        Workspace workspace = workspace("audit-producer-revoke");
        ProviderUser member = persistUser("audit-producer-revoke-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.ADMIN);

        membershipService.removeMembership(workspace.getId(), accountId(member));

        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .containsExactly(ConfigAuditAction.DELETED);
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void hidingAMemberIsRecordedBecauseItOutlivesOrgRemoval() {
        Workspace workspace = workspace("audit-producer-hidden");
        ProviderUser member = persistUser("audit-producer-hidden-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);

        membershipService.updateMemberVisibility(workspace.getId(), accountId(member), true);

        assertThat(snapshotsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .as("hidden decides whether access survives leaving the org")
                .anyMatch(newValue -> newValue.contains("\"hidden\":true"));
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void aRoleChangedByOrgSyncIsRecorded() {
        Workspace workspace = workspace("audit-producer-sync");
        ProviderUser member = persistUser("audit-producer-sync-member");
        // A role the provider set: sync may change it, unlike one that a person set.
        membershipService.createMembership(workspace, accountId(member), Membership.WorkspaceRole.MEMBER);

        ProviderSyncs.sync(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                Map.of(member.getId(), ProviderMembers.Role.ADMIN));

        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE)).contains(ConfigAuditAction.UPDATED);
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void anIncompleteMemberListAddsAndRestoresWithARecordAndLeavesOutWhoLeftThemselves() {
        Workspace workspace = workspace("audit-producer-partial");
        ProviderSyncs.designate(workspace);
        ProviderUser added = persistUser("audit-producer-partial-new");
        ProviderUser returned = persistUser("audit-producer-partial-returned");
        ProviderUser removed = persistUser("audit-producer-partial-removed");
        ProviderUser omitted = persistUser("audit-producer-partial-omitted");
        ProviderUser left = persistUser("audit-producer-partial-left");
        membershipService.createMembership(workspace, accountId(returned), Membership.WorkspaceRole.ADMIN);
        membershipService.createMembership(workspace, accountId(removed), Membership.WorkspaceRole.MEMBER);
        membershipService.createMembership(workspace, accountId(omitted), Membership.WorkspaceRole.MEMBER);
        membershipService.createMembership(workspace, accountId(left), Membership.WorkspaceRole.MEMBER);
        ProviderSyncs.grant(transactionTemplate, providerSyncLocks, providerMembers, workspace, returned.getId(), null);
        // The next sync adds back whom an admin removed and the provider still lists.
        membershipService.removeMembership(workspace.getId(), accountId(removed));
        // The stored roster still names this one, whom the provider lists no more.
        membershipService.removeMembership(workspace.getId(), accountId(omitted));
        membershipService.leave(workspace.getId(), accountId(left));
        entityManager.flush();
        int before = rowsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE).size();

        int members = ProviderSyncs.ensure(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                Set.of(added.getId(), returned.getId(), removed.getId(), omitted.getId(), left.getId()),
                Set.of(added.getId(), returned.getId(), removed.getId(), left.getId()));

        assertThat(members).isEqualTo(3);
        assertThat(entityManager
                        .createQuery(
                                "SELECT m.id.accountId FROM Membership m WHERE m.workspace = :workspace AND m.leftAt IS NULL",
                                Long.class)
                        .setParameter("workspace", workspace)
                        .getResultList())
                .contains(accountId(added), accountId(returned), accountId(removed))
                .doesNotContain(accountId(omitted), accountId(left));
        var recorded = rowsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE);
        assertThat(recorded).hasSize(before + 3);
        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE).stream()
                        .filter(ConfigAuditAction.CREATED::equals))
                .hasSize(3);
    }

    private Workspace workspace(String slug) {
        Workspace workspace =
                createWorkspace(slug, "Audit Workspace", slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
        long admin = Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId());
        WorkspaceRequest.open(admin, workspace, Membership.WorkspaceRole.ADMIN);
        return workspace;
    }

    private List<ConfigAuditAction> actionsFor(Workspace workspace, ConfigAuditEntityType entityType) {
        return rowsFor(workspace, entityType).stream()
                .map(ConfigAuditEvent::getAction)
                .toList();
    }

    private List<String> snapshotsFor(Workspace workspace, ConfigAuditEntityType entityType) {
        return rowsFor(workspace, entityType).stream()
                .map(row -> row.getNewValue() == null ? "" : row.getNewValue())
                .toList();
    }

    private List<ConfigAuditEvent> rowsFor(Workspace workspace, ConfigAuditEntityType entityType) {
        entityManager.flush();
        var filter = new ConfigAuditFilter(List.of(entityType), null, null, null, null, null, null);
        var start = TimeIdCursor.newestFirst(null);
        return WorkspaceTestFixtures.readInWorkspace(
                        jdbc,
                        workspace.getId(),
                        _ -> repository.findForWorkspace(
                                workspace.getId(), filter, start.at(), start.id(), PageRequest.of(0, 50)))
                .stream()
                .sorted(Comparator.comparing(ConfigAuditEvent::getId))
                .toList();
    }
}
