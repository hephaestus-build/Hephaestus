package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withAccountPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.WorkspaceGroup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitLabOrganizationLinkServiceTest extends BaseUnitTest {

    private static final String GROUP = "course/intro";
    private static final String PROJECT = GROUP + "/team-1/demo";
    private static final long PROVIDER_ID = 10L;
    private static final long OWNER = 1L;
    private static final long SECOND = 2L;
    private static final ConnectionFencingToken FENCING_TOKEN =
            new ConnectionFencingToken(7L, IntegrationKind.GITLAB, 0, 0);

    @Mock
    private WorkspaceRoots workspaces;

    @Mock
    private RepositorySources repositorySources;

    @Mock
    private ActiveConnections sources;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private RepositorySourceLocks sourceLocks;

    @Mock
    private GroupRepository groups;

    @Mock
    private WorkspaceGroupRepository workspaceGroups;

    @Mock
    private ConnectedProjectRepository connected;

    private GitLabOrganizationLinkService service;
    private GitLabProjectWriteAccess writeAccess;

    @BeforeEach
    void setUp() {
        service = new GitLabOrganizationLinkService(
                workspaces, groups, workspaceGroups, repositorySources, sources, locks, sourceLocks, mock());
        writeAccess = new GitLabProjectWriteAccess(sources, repositorySources, groups, workspaceGroups, connected);
        var source = withAccountPath(gitLab(7L, 42L, "https://gitlab.example.test"), GROUP);
        lenient().when(sources.findActive(OWNER, IntegrationKind.GITLAB)).thenReturn(Optional.of(source));
        lenient().when(sources.findActive(SECOND, IntegrationKind.GITLAB)).thenReturn(Optional.of(source));
        lenient().when(sources.findActive(OWNER, 7L)).thenReturn(Optional.of(source));
        lenient()
                .when(repositorySources.serverId(OWNER, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(PROVIDER_ID));
        lenient()
                .when(repositorySources.serverId(SECOND, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(PROVIDER_ID));
    }

    @Test
    void shouldLetOnlyTheHolderOfTheGroupWriteAStoredProjectWhenBothConnectIt() {
        Group held = storedGroup();
        var stored = storedProject(PROJECT);
        when(connected.findIdCovering(OWNER, 7L, 701L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(70L));
        when(connected.findIdCovering(SECOND, 7L, 701L)).thenReturn(Optional.of(71L));
        when(workspaceGroups.findByWorkspaceIdAndConnectionId(OWNER, 7L))
                .thenReturn(Optional.of(new WorkspaceGroup(5L, OWNER, 7L)));
        when(workspaceGroups.findByGroupId(5L)).thenReturn(Optional.of(new WorkspaceGroup(5L, OWNER, 7L)));
        when(groups.findById(5L)).thenReturn(Optional.of(held));
        when(groups.findByConnectionIdAndServerIdAndNativeId(7L, PROVIDER_ID, 42L))
                .thenReturn(Optional.of(held));

        assertThat(writeAccess.mayWrite(OWNER, stored))
                .as("a project that the workspace does not connect")
                .isFalse();
        assertThat(writeAccess.mayWrite(OWNER, stored)).isTrue();
        assertThat(writeAccess.mayWrite(SECOND, stored))
                .as("another workspace holds the group")
                .isFalse();
    }

    @Test
    void shouldLetAWorkspaceWriteBelowItsConnectedPathWhenNobodyHoldsTheGroup() {
        when(connected.findIdCovering(SECOND, 7L, 701L)).thenReturn(Optional.of(71L));

        assertThat(writeAccess.mayWrite(SECOND, storedProject(PROJECT))).isTrue();
        assertThat(writeAccess.mayWrite(SECOND, storedProject(GROUP + "-other/project")))
                .as("a project outside the group")
                .isFalse();
        when(repositorySources.serverId(SECOND, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(PROVIDER_ID + 1));
        assertThat(writeAccess.mayWrite(SECOND, storedProject(PROJECT)))
                .as("a project of another GitLab")
                .isFalse();
    }

    @Test
    void shouldLinkTheGroupOnTheConnectedInstanceWhenAnotherInstanceHasTheSameId() {
        Group onThisInstance = storedGroup();
        when(groups.findByConnectionIdAndServerIdAndNativeId(7L, PROVIDER_ID, 42L))
                .thenReturn(Optional.of(onThisInstance));
        when(locks.hold(SECOND, FENCING_TOKEN)).thenReturn(Optional.of(new LockedConnection(FENCING_TOKEN, 0)));
        when(workspaces.linkOrganization(SECOND, 7L, 5L)).thenReturn(true);

        service.link(workspace(SECOND));

        verify(workspaces).linkOrganization(SECOND, 7L, 5L);
    }

    @Test
    void shouldNotLinkAGroupThatAnotherWorkspaceHolds() {
        when(groups.findByConnectionIdAndServerIdAndNativeId(7L, PROVIDER_ID, 42L))
                .thenReturn(Optional.of(storedGroup()));
        when(workspaceGroups.findByGroupId(5L)).thenReturn(Optional.of(new WorkspaceGroup(5L, OWNER, 7L)));

        service.link(workspace(SECOND));

        verifyNoInteractions(workspaces);
    }

    @Test
    void shouldLinkNothingWithoutAnActiveConnection() {
        when(repositorySources.serverId(SECOND, IntegrationKind.GITLAB.path())).thenReturn(Optional.empty());

        service.link(workspace(SECOND));

        verifyNoInteractions(workspaces, groups);
    }

    @Test
    void shouldStoreThePathThatTheConnectedGroupHasNow() {
        Group stored = storedGroup();
        when(groups.findByConnectionIdAndServerIdAndNativeId(7L, PROVIDER_ID, 42L))
                .thenReturn(Optional.of(stored));
        when(sourceLocks.recordGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .thenReturn(Optional.of(42L));

        assertThat(service.storeGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .isTrue();

        // Every writer of the two rows locks the workspace first.
        var order = inOrder(workspaces, sourceLocks);
        order.verify(workspaces).renameAccount(OWNER, 7L, "course/renamed");
        order.verify(sourceLocks).recordGroupPath(OWNER, FENCING_TOKEN, "course/renamed");
        assertThat(stored.getFullPath()).isEqualTo("course/renamed");
    }

    @Test
    void shouldStoreNothingWhenTheGroupKeptItsPath() {
        assertThat(service.storeGroupPath(OWNER, FENCING_TOKEN, GROUP)).isFalse();

        verifyNoInteractions(workspaces, locks, sourceLocks, groups);
    }

    @Test
    void shouldFailWhenTheConnectionEndedAfterThePathWasRead() {
        when(sourceLocks.recordGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.storeGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .isInstanceOf(ConnectionEndedException.class);
        verifyNoInteractions(groups);
    }

    private static Workspace workspace(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setAccountLogin(GROUP);
        return workspace;
    }

    private static Group storedGroup() {
        var group = new Group();
        group.setId(5L);
        group.setServerId(PROVIDER_ID);
        group.setFullPath(GROUP);
        return group;
    }

    private static Project storedProject(String path) {
        var project = new Project();
        project.setId(701L);
        project.setNativeId(700L);
        project.setServerId(PROVIDER_ID);
        project.setPathWithNamespace(path);
        return project;
    }
}
