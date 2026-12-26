package de.tum.cit.aet.hephaestus.accounts.auditlog.internal;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditAction;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditFilter;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.PublicActivityChoice;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSettingsService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import jakarta.persistence.EntityManager;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

class ConfigAuditProducerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ProviderSyncLocks providerSyncLocks;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private MembershipService membershipService;

    @Autowired
    private WorkspaceSettingsService settingsService;

    @Autowired
    private ConfigAuditEventRepository repository;

    private final EntityManager entityManager;

    @Autowired
    ConfigAuditProducerIntegrationTest(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @AfterEach
    void clearWorkspaceContext() {
        WorkspaceContextHolder.clearContext();
    }

    @Test
    @Transactional
    void changingARoleIsRecorded() {
        Workspace workspace = workspace("audit-producer-role");
        User member = persistUser("audit-producer-role-member");

        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        membershipService.assignRole(workspace.getId(), accountId(member), Membership.WorkspaceRole.ADMIN);

        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .containsExactly(ConfigAuditAction.UPDATED);
    }

    @Test
    @Transactional
    void revokingAMembershipIsRecorded() {
        Workspace workspace = workspace("audit-producer-revoke");
        User member = persistUser("audit-producer-revoke-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.ADMIN);

        membershipService.removeMembership(workspace.getId(), accountId(member));

        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .containsExactly(ConfigAuditAction.DELETED);
    }

    @Test
    @Transactional
    void hidingAMemberIsRecordedBecauseItOutlivesOrgRemoval() {
        Workspace workspace = workspace("audit-producer-hidden");
        User member = persistUser("audit-producer-hidden-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);

        membershipService.updateMemberVisibility(workspace.getId(), accountId(member), true);

        assertThat(snapshotsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .as("hidden decides whether access survives leaving the org")
                .anyMatch(newValue -> newValue.contains("\"hidden\":true"));
    }

    @Test
    @Transactional
    void aRoleChangedByOrgSyncIsRecorded() {
        Workspace workspace = workspace("audit-producer-sync");
        User member = persistUser("audit-producer-sync-member");
        // A role the provider set: sync may change it, unlike one that a person set.
        membershipService.createMembership(workspace, accountId(member), Membership.WorkspaceRole.MEMBER);

        ProviderSyncs.sync(
                transactionTemplate,
                providerSyncLocks,
                membershipService,
                workspace,
                Map.of(member.getId(), Membership.WorkspaceRole.ADMIN));

        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE)).contains(ConfigAuditAction.UPDATED);
    }

    @Test
    @Transactional
    void anIncompleteMemberListAddsAndRestoresWithARecordAndLeavesOutWhoLeftThemselves() {
        Workspace workspace = workspace("audit-producer-partial");
        User added = persistUser("audit-producer-partial-new");
        User returned = persistUser("audit-producer-partial-returned");
        User removed = persistUser("audit-producer-partial-removed");
        User omitted = persistUser("audit-producer-partial-omitted");
        User left = persistUser("audit-producer-partial-left");
        membershipService.createMembership(workspace, accountId(returned), Membership.WorkspaceRole.ADMIN);
        membershipService.createMembership(workspace, accountId(removed), Membership.WorkspaceRole.MEMBER);
        membershipService.createMembership(workspace, accountId(omitted), Membership.WorkspaceRole.MEMBER);
        membershipService.createMembership(workspace, accountId(left), Membership.WorkspaceRole.MEMBER);
        ProviderSyncs.grant(
                transactionTemplate, providerSyncLocks, membershipService, workspace, returned.getId(), null);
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
                membershipService,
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

    @Test
    @Transactional
    void togglingPublicVisibilityIsRecorded() {
        Workspace workspace = workspace("audit-producer-visibility");

        settingsService.updatePublicActivity(workspace.getId(), new PublicActivityChoice(true, false, false));

        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_VISIBILITY))
                .containsExactly(ConfigAuditAction.UPDATED);
    }

    @Test
    @Transactional
    void aNoOpVisibilityUpdateIsNotRecorded() {
        Workspace workspace = workspace("audit-producer-noop");
        settingsService.updatePublicActivity(workspace.getId(), new PublicActivityChoice(true, false, false));

        settingsService.updatePublicActivity(workspace.getId(), new PublicActivityChoice(true, false, false));

        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_VISIBILITY))
                .as("re-submitting a form unchanged must not add a row that says nothing")
                .containsExactly(ConfigAuditAction.UPDATED);
    }

    private Workspace workspace(String slug) {
        Workspace workspace =
                createWorkspace(slug, "Audit Workspace", slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
        ensureAdminMembership(workspace);
        WorkspaceContextHolder.setContext(
                WorkspaceContext.fromWorkspace(workspace, Set.of(Membership.WorkspaceRole.ADMIN), null));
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

    // Unscoped tenancy reads are empty; bind the workspace before reading audit rows.
    private List<ConfigAuditEvent> rowsFor(Workspace workspace, ConfigAuditEntityType entityType) {
        entityManager.flush();
        var filter = new ConfigAuditFilter(List.of(entityType), null, null, null, null, null, null);
        return repository.findForWorkspace(workspace.getId(), filter, null, null, PageRequest.of(0, 50)).stream()
                .sorted(Comparator.comparing(ConfigAuditEvent::getId))
                .toList();
    }
}
