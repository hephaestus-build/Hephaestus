package de.tum.cit.aet.hephaestus.accounts.audit;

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
import org.assertj.core.api.InstanceOfAssertFactories;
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

    /** One workspace takes each change in turn; an assertion reads the entries that its change added. */
    @Test
    @Transactional
    void shouldRecordEachChangeOfAMembership() {
        Workspace workspace = workspace("audit-producer-members");
        User member = persistUser("audit-producer-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);

        membershipService.assignRole(workspace.getId(), accountId(member), Membership.WorkspaceRole.ADMIN);
        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .containsExactly(ConfigAuditAction.UPDATED);

        membershipService.updateMemberVisibility(workspace.getId(), accountId(member), true);
        assertThat(rowsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .hasSize(2)
                .last()
                .extracting(ConfigAuditEvent::getNewValue, InstanceOfAssertFactories.STRING)
                .as("hidden decides whether access survives leaving the org")
                .contains("\"hidden\":true");

        membershipService.removeMembership(workspace.getId(), accountId(member));
        assertThat(actionsFor(workspace, ConfigAuditEntityType.WORKSPACE_ROLE))
                .containsExactly(ConfigAuditAction.UPDATED, ConfigAuditAction.UPDATED, ConfigAuditAction.DELETED);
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
    void shouldRecordAChangeOfThePublicVisibilityOnceWhenTheSameChoiceIsSentTwice() {
        Workspace workspace = workspace("audit-producer-visibility");
        var choice = new PublicActivityChoice(true, false, false);

        settingsService.updatePublicActivity(workspace.getId(), choice);
        settingsService.updatePublicActivity(workspace.getId(), choice);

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

    // Unscoped tenancy reads are empty; bind the workspace before reading audit rows.
    private List<ConfigAuditEvent> rowsFor(Workspace workspace, ConfigAuditEntityType entityType) {
        entityManager.flush();
        var filter = new ConfigAuditFilter(List.of(entityType), null, null, null, null, null, null);
        return repository.findForWorkspace(workspace.getId(), filter, null, null, PageRequest.of(0, 50)).stream()
                .sorted(Comparator.comparing(ConfigAuditEvent::getId))
                .toList();
    }
}
