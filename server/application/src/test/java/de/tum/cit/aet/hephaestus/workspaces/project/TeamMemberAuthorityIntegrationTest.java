package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class TeamMemberAuthorityIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ProjectTeams teams;

    @Autowired
    private WorkspaceMemberships memberships;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private Removals removals;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private TeamProjectRows rows;
    private Workspace course;
    private long workspace;
    private long otherWorkspace;
    private long student;
    private long classmate;
    private UUID team;
    private UUID otherTeam;

    @BeforeEach
    void setUp() {
        rows = new TeamProjectRows(jdbc);
        course = workspaces.save(WorkspaceTestFixtures.activeWorkspace("design-" + UUID.randomUUID()));
        var other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("testing-" + UUID.randomUUID()));
        workspace = Objects.requireNonNull(course.getId());
        otherWorkspace = Objects.requireNonNull(other.getId());
        student = Objects.requireNonNull(persistAccount("Ada").getId());
        classmate = Objects.requireNonNull(persistAccount("Grace").getId());
        workspaceMembershipService.createMembership(course, student, WorkspaceRole.MEMBER);
        workspaceMembershipService.createMembership(course, classmate, WorkspaceRole.MEMBER);
        workspaceMembershipService.createMembership(other, student, WorkspaceRole.ADMIN);
        team = rows.team(workspace, "Cups", student, classmate);
        otherTeam = rows.team(otherWorkspace, "Cups", student);
    }

    @Test
    void shouldLockOnlyTheRequestedMemberWhenTheAccountBelongsToBothWorkspaces() {
        var separate = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        transactions.executeWithoutResult(status -> {
            assertThat(removals.holdForAccount(student, Removals.AccountWrite.RECORD))
                    .isTrue();
            assertThat(teams.lockCurrentMember(workspace, otherTeam, student)).isFalse();
            assertThat(teams.lockCurrentMember(workspace, team, student)).isTrue();

            // The final denial alone cannot tell whether an earlier query locked a foreign row.
            separate.executeWithoutResult(probe -> {
                assertThat(jdbc.queryForList(
                                "SELECT id FROM project_team WHERE (workspace_id, id) IN ((?, ?), (?, ?)) FOR UPDATE"
                                        + " SKIP LOCKED",
                                UUID.class,
                                workspace,
                                team,
                                otherWorkspace,
                                otherTeam))
                        .containsExactly(otherTeam);
                String writable = "SELECT account_id FROM project_team_member"
                        + " WHERE workspace_id = ? AND team_id = ? FOR UPDATE SKIP LOCKED";
                assertThat(jdbc.queryForList(writable, Long.class, workspace, team))
                        .containsExactly(classmate);
                assertThat(jdbc.queryForList(writable, Long.class, otherWorkspace, otherTeam))
                        .containsExactly(student);
            });
        });

        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, classmate);
        assertThat(rows.members(otherTeam)).containsExactly(student);
    }

    @Test
    void shouldRevokeOnlyTheDepartedMembershipWhenTheStudentLeavesAndReturnsAsAdmin() {
        assertThat(memberships.activeRole(workspace, student)).contains(WorkspaceRole.MEMBER);
        assertThat(admitted(workspace, team)).isTrue();

        workspaceMembershipService.leave(workspace, student);

        assertThat(memberships.hasMembership(workspace, student)).isTrue();
        assertThat(memberships.activeRole(workspace, student)).isEmpty();
        assertThat(admitted(workspace, team)).isFalse();
        assertThat(rows.members(team)).containsExactly(classmate);
        assertThat(memberships.activeRole(otherWorkspace, student)).contains(WorkspaceRole.ADMIN);
        assertThat(admitted(otherWorkspace, otherTeam)).isTrue();
        assertThat(rows.members(otherTeam)).containsExactly(student);

        workspaceMembershipService.createMembership(course, student, WorkspaceRole.ADMIN);

        assertThat(memberships.activeRole(workspace, student)).contains(WorkspaceRole.ADMIN);
        assertThat(admitted(workspace, team)).isFalse();
        assertThat(rows.members(team)).containsExactly(classmate);
        assertThat(admitted(otherWorkspace, otherTeam)).isTrue();
    }

    @Test
    void shouldRefuseAStoredMemberWhenTheTeamIsRemoved() {
        assertThat(admitted(workspace, team)).isTrue();
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE workspace_id = ? AND id = ?", workspace, team);

        assertThat(rows.removed(team)).isTrue();
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, classmate);
        assertThat(admitted(workspace, team)).isFalse();
        assertThat(admitted(otherWorkspace, otherTeam)).isTrue();
    }

    @Test
    void shouldRefuseToLockAMemberWhenTheCallerHasNoTransaction() {
        assertThatThrownBy(() -> teams.lockCurrentMember(workspace, team, student))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private boolean admitted(long workspaceId, UUID teamId) {
        return Objects.requireNonNull(transactions.execute(status -> {
            assertThat(removals.holdForAccount(student, Removals.AccountWrite.RECORD))
                    .isTrue();
            return teams.lockCurrentMember(workspaceId, teamId, student);
        }));
    }
}
