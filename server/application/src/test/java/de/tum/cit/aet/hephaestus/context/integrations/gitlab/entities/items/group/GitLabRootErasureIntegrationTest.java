package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.AcrossWorkspaces;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Which groups and members go when a workspace lets a group go, and which stay for another workspace. */
class GitLabRootErasureIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://gitlab.example.com";

    @Autowired
    private ConnectionErasures disconnects;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private GroupRepository groups;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private ProviderUserRepository users;

    /** The owner of the tables, because row security hides what a workspace set. */
    private final JdbcTemplate jdbc = PostgreSQLTestContainer.ownerJdbc();

    private IdentityProvider provider;
    private long person;
    private Workspace courseWorkspace;
    private Group course;
    private Group team;
    private Group subteam;

    @BeforeEach
    void aCourseWithATeamAndASubteam() {
        databaseTestUtils.cleanDatabase();
        provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, SERVER)));
        person = users.saveAndFlush(TestUserFactory.createUser(8101L, "student", provider))
                .getId();
        courseWorkspace = connect(500L, "course");
        course = group(courseWorkspace, 500L, null, "course");
        WorkspaceTestFixtures.linkGroup(courseWorkspace, course.getId());
        team = group(courseWorkspace, 501L, course, "course/team");
        subteam = group(courseWorkspace, 502L, team, "course/team/sub");
    }

    @Test
    void shouldDeleteTheGroupWithEverythingBelowItAndItsMembers() {
        Workspace workspace = courseWorkspace;
        var other = connect(600L, "elsewhere");
        Group elsewhere = group(other, 600L, null, "elsewhere");
        WorkspaceTestFixtures.linkGroup(other, elsewhere.getId());
        hide(workspace, team);

        disconnect(workspace);

        assertThat(storedGroups()).containsExactly(elsewhere.getId());
        assertThat(groupsWithMembers()).containsExactly(elsewhere.getId());
        assertThat(settings()).isEmpty();
    }

    @Test
    void shouldKeepASubgroupThatAnotherWorkspaceHolds() {
        Workspace departing = courseWorkspace;
        Workspace staying = connect(501L, "course/team");
        var otherTeam = group(staying, 501L, null, "course/team");
        WorkspaceTestFixtures.linkGroup(staying, otherTeam.getId());
        hide(departing, subteam);
        var otherSubteam = group(staying, 502L, otherTeam, "course/team/sub");
        hide(staying, otherSubteam);

        disconnect(departing);

        assertThat(storedGroups()).containsExactly(otherTeam.getId(), otherSubteam.getId());
        assertThat(groupsWithMembers()).containsExactly(otherTeam.getId(), otherSubteam.getId());
        assertThat(settings()).containsExactly(staying.getId());
        assertThat(parentOf(otherTeam)).isNull();
    }

    @Test
    void shouldKeepAGroupBelowOneThatAnotherWorkspaceHolds() {
        Workspace departing = connect(502L, "course/team/sub");
        var root = group(departing, 502L, null, "course/team/sub");
        WorkspaceTestFixtures.linkGroup(departing, root.getId());
        Workspace staying = courseWorkspace;
        hide(departing, root);
        hide(staying, subteam);

        disconnect(departing);

        assertThat(storedGroups()).containsExactly(course.getId(), team.getId(), subteam.getId());
        assertThat(parentOf(subteam)).isEqualTo(team.getId());
        assertThat(settings()).containsExactly(staying.getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveNoGroupWhenTheWorkspacesOfAGroupAndItsSubgroupEndTogether(boolean aboveFirst) {
        Workspace above = courseWorkspace;
        Workspace below = connect(501L, "course/team");
        WorkspaceTestFixtures.linkGroup(
                below, group(below, 501L, null, "course/team").getId());
        Workspace first = aboveFirst ? above : below;
        Workspace second = aboveFirst ? below : above;

        var met = meetings.meet(
                Tx.stopping(() -> disconnect(first), "SELECT id FROM gitlab.\"group\""),
                Tx.running(() -> disconnect(second)));

        assertThat(met.first()).isTrue();
        assertThat(met.second()).isTrue();
        assertThat(storedGroups()).isEmpty();
        assertThat(groupsWithMembers()).isEmpty();
    }

    @Test
    void shouldDeleteTheProjectsThatNoOtherWorkspaceReads() {
        Workspace departing = courseWorkspace;
        Workspace staying = connect(501L, "course/team");
        var otherTeam = group(staying, 501L, null, "course/team");
        WorkspaceTestFixtures.linkGroup(staying, otherTeam.getId());
        Project exclusive = project(901L, "course/team/exclusive");
        Project shared = project(902L, "course/team/shared");
        connected.saveAndFlush(ConnectedProjectFixtures.connected(departing.getId(), exclusive));
        connected.saveAndFlush(ConnectedProjectFixtures.connected(departing.getId(), shared));
        connected.saveAndFlush(ConnectedProjectFixtures.connected(staying.getId(), shared));

        disconnect(departing);

        assertThat(AcrossWorkspaces.all(projects)).extracting(Project::getId).containsExactly(shared.getId());
        assertThat(connected.findAllByWorkspaceId(departing.getId())).isEmpty();
        assertThat(connected.findAllByWorkspaceId(staying.getId())).hasSize(1);
    }

    /** A project can outlive its group: another workspace reads it, or its deletion is refused for now. */
    @Test
    void shouldKeepAProjectThatIsStillStoredWithoutItsGroup() {
        Workspace workspace = courseWorkspace;
        long project = project(900L, "course/team/app").getId();

        disconnect(workspace);

        assertThat(storedGroups()).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT id FROM gitlab.project WHERE id = ? AND group_id IS NULL", Long.class, project))
                .containsExactly(project);
    }

    private Group group(Workspace workspace, long nativeId, @Nullable Group parent, String path) {
        var row = new Group();
        row.setWorkspaceId(workspace.getId());
        row.setConnectionId(WorkspaceTestFixtures.connectionOf(workspace));
        row.setServerId(serverId());
        row.setNativeId(nativeId);
        row.setParentGroup(parent);
        row.setFullPath(path);
        OrganizationJobs.workspace(workspace.getId()).run(() -> groups.saveAndFlush(row));
        jdbc.update(
                "INSERT INTO gitlab.group_member (group_id, user_id, origin) VALUES (?, ?, 'DIRECT')",
                row.getId(),
                person);
        return row;
    }

    private Project project(long nativeId, String path) {
        var row = new Project();
        row.setServerId(serverId());
        row.setNativeId(nativeId);
        row.setPathWithNamespace(path);
        row.setGroup(team);
        return projects.saveAndFlush(row);
    }

    private Workspace connect(long groupNativeId, String path) {
        return WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(path).withSlug("holds-" + groupNativeId),
                SERVER,
                groupNativeId);
    }

    private boolean disconnect(Workspace workspace) {
        var connection = connections
                .findByIdAndWorkspaceId(WorkspaceTestFixtures.sourceId(workspace.getId()), workspace.getId())
                .orElseThrow();
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> transactions.executeWithoutResult(status -> disconnects.erase(new WorkspaceConnectionRef(
                        connection.getKind(),
                        workspace.getId(),
                        connection.getProviderAccountId(),
                        connection.getId()))));
        return true;
    }

    private void hide(Workspace workspace, Group group) {
        jdbc.update(
                "INSERT INTO gitlab.workspace_group_settings (workspace_id, group_id, hidden) VALUES (?, ?, true)",
                workspace.getId(),
                group.getId());
    }

    private List<Long> storedGroups() {
        return jdbc.query("SELECT id FROM gitlab.\"group\" ORDER BY native_id", (row, number) -> row.getLong(1));
    }

    private List<Long> groupsWithMembers() {
        return jdbc.query(
                "SELECT m.group_id FROM gitlab.group_member m JOIN gitlab.\"group\" g ON g.id = m.group_id"
                        + " ORDER BY g.native_id",
                (row, number) -> row.getLong(1));
    }

    private List<Long> settings() {
        return jdbc.query("SELECT workspace_id FROM gitlab.workspace_group_settings", (row, number) -> row.getLong(1));
    }

    private @Nullable Long parentOf(Group group) {
        return jdbc.queryForObject(
                "SELECT parent_group_id FROM gitlab.\"group\" WHERE id = ?", Long.class, group.getId());
    }

    private long serverId() {
        return Objects.requireNonNull(provider.getId());
    }
}
