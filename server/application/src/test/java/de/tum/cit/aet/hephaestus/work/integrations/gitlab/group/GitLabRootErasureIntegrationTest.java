package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.AcrossWorkspaces;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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
    private UserRepository users;

    /** The owner of the tables, because row security hides what a workspace set. */
    private final JdbcTemplate jdbc = PostgreSQLTestContainer.ownerJdbc();

    private IdentityProvider provider;
    private long person;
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
        course = group(500L, null, "course");
        team = group(501L, course, "course/team");
        subteam = group(502L, team, "course/team/sub");
    }

    @Test
    void shouldDeleteTheGroupWithEverythingBelowItAndItsMembers() {
        Workspace workspace = holding(500L, course);
        Group elsewhere = group(600L, null, "elsewhere");
        hide(workspace, team);

        disconnect(workspace);

        assertThat(storedGroups()).containsExactly(elsewhere.getId());
        assertThat(groupsWithMembers()).containsExactly(elsewhere.getId());
        assertThat(settings()).isEmpty();
    }

    @Test
    void shouldKeepASubgroupThatAnotherWorkspaceHolds() {
        Workspace departing = holding(500L, course);
        Workspace staying = holding(501L, team);
        hide(departing, subteam);
        hide(staying, subteam);

        disconnect(departing);

        assertThat(storedGroups()).containsExactly(team.getId(), subteam.getId());
        assertThat(groupsWithMembers()).containsExactly(team.getId(), subteam.getId());
        assertThat(settings()).containsExactly(staying.getId());
        assertThat(parentOf(team)).isNull();
    }

    @Test
    void shouldKeepAGroupBelowOneThatAnotherWorkspaceHolds() {
        Workspace departing = holding(502L, subteam);
        Workspace staying = holding(500L, course);
        hide(departing, subteam);
        hide(staying, subteam);

        disconnect(departing);

        assertThat(storedGroups()).containsExactly(course.getId(), team.getId(), subteam.getId());
        assertThat(parentOf(subteam)).isEqualTo(team.getId());
        assertThat(settings()).containsExactly(staying.getId());
    }

    /** Each still sees the hold of the other when it reads the groups, unless it waits for the other to end. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveNoGroupWhenTheWorkspacesOfAGroupAndItsSubgroupEndTogether(boolean aboveFirst) {
        Workspace above = holding(500L, course);
        Workspace below = holding(501L, team);
        Workspace first = aboveFirst ? above : below;
        Workspace second = aboveFirst ? below : above;

        var met = meetings.meet(
                Tx.stopping(() -> disconnect(first), "WITH RECURSIVE above"), Tx.running(() -> disconnect(second)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(storedGroups()).isEmpty();
        assertThat(groupsWithMembers()).isEmpty();
    }

    @Test
    void shouldDeleteTheProjectsThatNoOtherWorkspaceReads() {
        Workspace departing = holding(500L, course);
        Workspace staying = holding(501L, team);
        Project exclusive = project(901L, "course/team/exclusive");
        Project shared = project(902L, "course/team/shared");
        connected.saveAndFlush(ConnectedProjectFixtures.connected(departing.getId(), exclusive));
        connected.saveAndFlush(ConnectedProjectFixtures.connected(departing.getId(), shared));
        connected.saveAndFlush(ConnectedProjectFixtures.connected(staying.getId(), shared));

        disconnect(departing);

        assertThat(AcrossWorkspaces.read(projects::findAll))
                .extracting(Project::getId)
                .containsExactly(shared.getId());
        assertThat(connected.findAllByWorkspaceId(departing.getId())).isEmpty();
        assertThat(connected.findAllByWorkspaceId(staying.getId())).hasSize(1);
    }

    /** A project can outlive its group: another workspace reads it, or its deletion is refused for now. */
    @Test
    void shouldKeepAProjectThatIsStillStoredWithoutItsGroup() {
        Workspace workspace = holding(500L, course);
        long project = project(900L, "course/team/app").getId();

        disconnect(workspace);

        assertThat(storedGroups()).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT id FROM gitlab.project WHERE id = ? AND group_id IS NULL", Long.class, project))
                .containsExactly(project);
    }

    private Group group(long nativeId, @Nullable Group parent, String path) {
        var row = new Group();
        row.setProviderId(providerId());
        row.setNativeId(nativeId);
        row.setParentGroup(parent);
        row.setFullPath(path);
        row = groups.saveAndFlush(row);
        jdbc.update(
                "INSERT INTO gitlab.group_member (group_id, user_id, origin) VALUES (?, ?, 'DIRECT')",
                row.getId(),
                person);
        return row;
    }

    private Project project(long nativeId, String path) {
        var row = new Project();
        row.setProviderId(providerId());
        row.setNativeId(nativeId);
        row.setPathWithNamespace(path);
        row.setGroup(team);
        return projects.saveAndFlush(row);
    }

    private Workspace holding(long groupNativeId, Group group) {
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(group.getFullPath()).withSlug("holds-" + groupNativeId),
                SERVER,
                groupNativeId);
        WorkspaceTestFixtures.linkGroup(workspace, group.getId());
        return workspace;
    }

    private boolean disconnect(Workspace workspace) {
        var connection = connections
                .findByIdAndWorkspaceId(WorkspaceTestFixtures.sourceId(workspace.getId()), workspace.getId())
                .orElseThrow();
        transactions.executeWithoutResult(status -> disconnects.erase(new WorkspaceConnectionRef(
                connection.getKind(), workspace.getId(), connection.getProviderAccountId(), connection.getId())));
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

    private long providerId() {
        return Objects.requireNonNull(provider.getId());
    }
}
