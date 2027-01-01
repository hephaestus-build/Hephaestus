package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Work that outlives its request, such as an open stream, asks for the access again and finds what is stored now. */
class StandingWorkspaceAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private EmergencyAccessRepository grants;

    @Autowired
    private StandingWorkspaceAccess access;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    private Workspace workspace;
    private long admin;
    private long instanceAdmin;

    @BeforeEach
    void setUpWorkspace() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        workspace = createWorkspace(
                "standing-" + suffix, "Standing", "standing", AccountType.ORG, persistUser("standing-owner-" + suffix));
        admin = Objects.requireNonNull(persistAccount("Admin " + suffix).getId());
        workspaceMembershipService.createMembership(workspace, admin, WorkspaceRole.ADMIN);
        instanceAdmin = Objects.requireNonNull(
                persistInstanceAdmin("Instance admin " + suffix).getId());
        assertThat(mayAdminister(admin)).isTrue();
        assertThat(mayAdminister(instanceAdmin)).as("without a grant").isFalse();
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> grants.saveAndFlush(
                        new EmergencyAccess(workspace, instanceAdmin, "Restore access", Instant.now())));
        assertThat(mayAdminister(instanceAdmin)).as("with a grant").isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE membership SET role = 'MEMBER' WHERE account_id = ?",
                "UPDATE membership SET left_at = now() WHERE account_id = ?",
                "UPDATE account SET status = 'BLOCKED' WHERE id = ?"
            })
    void shouldRefuseOnlyTheAdminWhoLostTheAccess(String loss) {
        jdbc.update(loss, admin);

        assertThat(mayAdminister(admin)).isFalse();
        assertThat(mayAdminister(instanceAdmin)).isTrue();
    }

    @Test
    void shouldRefuseAnInstanceAdminWhoseRoleIsRevoked() {
        jdbc.update("UPDATE account SET app_role = 'USER' WHERE id = ?", instanceAdmin);

        assertThat(mayAdminister(instanceAdmin)).isFalse();
        assertThat(mayAdminister(admin)).isTrue();
    }

    @Test
    void shouldStopEmergencyAccessAfterRevocationEvenForAMember() {
        workspaceMembershipService.createMembership(workspace, instanceAdmin, WorkspaceRole.MEMBER);
        assertThat(mayAdminister(instanceAdmin)).isTrue();
        jdbc.update(
                "UPDATE emergency_access SET ended_at = clock_timestamp() WHERE workspace_id = ?", workspace.getId());
        assertThat(mayAdminister(instanceAdmin)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = WorkspaceStatus.class,
            names = {"SUSPENDED", "PURGED"})
    void shouldRefuseEveryoneWhenTheWorkspaceNoLongerServesItsRoutes(WorkspaceStatus status) {
        workspaces.saveAndFlush(WorkspaceStatusFixture.withStatus(
                workspaces.findById(workspace.getId()).orElseThrow(), status));

        assertThat(mayAdminister(admin)).isFalse();
        assertThat(mayAdminister(instanceAdmin)).isFalse();
    }

    private boolean mayAdminister(long account) {
        return access.mayAdminister(Objects.requireNonNull(workspace.getId()), account);
    }
}
