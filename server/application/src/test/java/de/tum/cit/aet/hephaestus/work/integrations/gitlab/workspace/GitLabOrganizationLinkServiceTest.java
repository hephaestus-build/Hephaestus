package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.withAccountPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.Group;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.GroupRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.WorkspaceGroup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.List;
import java.util.Objects;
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
    private WorkspaceLookup workspaceLookup;

    @Mock
    private WorkspaceProviderAccounts providerAccounts;

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private OrganizationService organizations;

    @Mock
    private RepositorySources repositorySources;

    @Mock
    private WorkspaceRepositoryMonitors monitors;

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
    private Organization group;
    private Repository project;

    @BeforeEach
    void setUp() {
        service = new GitLabOrganizationLinkService(
                workspaces,
                workspaceLookup,
                providerAccounts,
                organizationRepository,
                organizations,
                repositorySources,
                monitors,
                sources,
                locks,
                sourceLocks,
                mock());
        writeAccess = new GitLabProjectWriteAccess(sources, repositorySources, groups, workspaceGroups, connected);
        IdentityProvider gitLab = TestEntities.gitProvider(PROVIDER_ID, IdentityProviderType.GITLAB);
        group = new Organization();
        group.setId(5L);
        group.setLogin(GROUP);
        group.setProviderId(Objects.requireNonNull(gitLab.getId()));
        project = new Repository();
        project.setId(701L);
        project.setNativeId(700L);
        project.setNameWithOwner(PROJECT);
        project.setProviderId(Objects.requireNonNull(gitLab.getId()));

        var source = withAccountPath(gitLab(7L, 42L, "https://gitlab.example.test"), GROUP);
        lenient().when(sources.findActive(OWNER, IntegrationKind.GITLAB)).thenReturn(Optional.of(source));
        lenient().when(sources.findActive(SECOND, IntegrationKind.GITLAB)).thenReturn(Optional.of(source));
        lenient().when(sources.findActive(OWNER, 7L)).thenReturn(Optional.of(source));
        Workspace owner = workspace(OWNER);
        lenient().when(providerAccounts.organizationId(OWNER, 7L)).thenReturn(Optional.of(group.getId()));
        Workspace second = workspace(SECOND);
        lenient().when(workspaceLookup.find(OWNER)).thenReturn(Optional.of(owner));
        lenient().when(workspaceLookup.find(SECOND)).thenReturn(Optional.of(second));
        lenient().when(providerAccounts.organizationBound(5L)).thenReturn(true);
        lenient()
                .when(providerAccounts.providerAccount(OWNER, 7L))
                .thenReturn(Optional.of(new WorkspaceProviderAccounts.ProviderAccount(GROUP)));
        lenient()
                .when(repositorySources.providerId(OWNER, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(PROVIDER_ID));
        lenient()
                .when(repositorySources.providerId(SECOND, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(PROVIDER_ID));
        lenient()
                .when(organizationRepository.findByLoginIgnoreCaseAndProviderId(GROUP, PROVIDER_ID))
                .thenReturn(Optional.of(group));
    }

    @Test
    void shouldLetOnlyTheGroupsOwnerRewriteAProjectBothMonitor() {
        when(organizationRepository.findById(5L)).thenReturn(Optional.of(group));
        var other = monitor(700L);
        other.setConnectionId(8L);
        when(monitors.monitorsOfRepository(OWNER, 701L))
                .thenReturn(List.of(other))
                .thenReturn(List.of(monitor(700L)));
        when(monitors.monitorsOfRepository(SECOND, 701L)).thenReturn(List.of(monitor(700L)));

        assertThat(service.mayWriteRepository(OWNER, project))
                .as("a monitor of another connection does not authorize the write")
                .isFalse();
        assertThat(service.mayWriteRepository(OWNER, project)).isTrue();
        assertThat(service.mayWriteRepository(SECOND, project))
                .as("a second workspace on the same group reads it with its own, possibly" + " narrower, credentials")
                .isFalse();
    }

    @Test
    void shouldRefuseARepositoryWithoutAMonitorForItsProviderId() {
        when(monitors.monitorsOfRepository(OWNER, 701L)).thenReturn(List.of());

        assertThat(service.mayWriteRepository(OWNER, project)).isFalse();
    }

    @Test
    void shouldLetOnlyTheHolderOfTheGroupWriteAStoredProjectWhenBothConnectIt() {
        Group held = storedGroup();
        var stored = storedProject(PROJECT);
        when(connected.findIdCovering(OWNER, 7L, 701L)).thenReturn(Optional.empty(), Optional.of(70L));
        when(connected.findIdCovering(SECOND, 7L, 701L)).thenReturn(Optional.of(71L));
        when(workspaceGroups.findByWorkspaceIdAndConnectionId(OWNER, 7L))
                .thenReturn(Optional.of(new WorkspaceGroup(5L, OWNER, 7L)));
        when(workspaceGroups.findByGroupId(5L)).thenReturn(Optional.of(new WorkspaceGroup(5L, OWNER, 7L)));
        when(groups.findById(5L)).thenReturn(Optional.of(held));
        when(groups.findByProviderIdAndNativeId(PROVIDER_ID, 42L)).thenReturn(Optional.of(held));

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
        when(repositorySources.providerId(SECOND, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(PROVIDER_ID + 1));
        assertThat(writeAccess.mayWrite(SECOND, storedProject(PROJECT)))
                .as("a project of another GitLab")
                .isFalse();
    }

    @Test
    void shouldLinkTheGroupOnTheConnectedInstanceWhenAnotherInstanceHasTheSamePath() {
        Organization onOtherInstance = new Organization();
        onOtherInstance.setId(6L);
        onOtherInstance.setLogin(GROUP);
        onOtherInstance.setProviderId(PROVIDER_ID + 1);
        when(repositorySources.providerId(SECOND, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(PROVIDER_ID + 1));
        when(organizationRepository.findByLoginIgnoreCaseAndProviderId(GROUP, PROVIDER_ID + 1))
                .thenReturn(Optional.of(onOtherInstance));
        when(locks.hold(SECOND, FENCING_TOKEN)).thenReturn(Optional.of(new LockedConnection(FENCING_TOKEN, 0)));
        when(workspaces.linkOrganization(SECOND, 7L, 6L)).thenReturn(true, false);
        Workspace second = workspace(SECOND);
        Workspace refused = workspace(SECOND);

        service.link(second);
        service.link(refused);

        verify(workspaces, times(2)).linkOrganization(SECOND, 7L, 6L);
    }

    @Test
    void shouldLinkNothingWithoutAnActiveConnection() {
        when(repositorySources.providerId(SECOND, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.empty());
        Workspace second = workspace(SECOND);

        service.link(second);

        verify(workspaces, never()).linkOrganization(anyLong(), anyLong(), anyLong());
        verify(organizationRepository, never()).findByLoginIgnoreCaseAndProviderId(any(), anyLong());
    }

    @Test
    void shouldStoreThePathThatTheConnectedGroupHasNow() {
        when(sourceLocks.recordGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .thenReturn(Optional.of(42L));

        assertThat(service.storeGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .isTrue();

        // Every writer of the two rows locks the workspace first.
        var order = inOrder(workspaces, sourceLocks, organizations);
        order.verify(workspaces).renameAccount(OWNER, 7L, "course/renamed");
        order.verify(sourceLocks).recordGroupPath(OWNER, FENCING_TOKEN, "course/renamed");
        order.verify(organizations).upsertIdentity(42L, "course/renamed", PROVIDER_ID);
    }

    @Test
    void shouldStoreNothingWhenTheGroupKeptItsPath() {
        assertThat(service.storeGroupPath(OWNER, FENCING_TOKEN, GROUP)).isFalse();

        verifyNoInteractions(workspaces, locks, sourceLocks, organizations);
    }

    @Test
    void shouldFailWhenTheConnectionEndedAfterThePathWasRead() {
        when(sourceLocks.recordGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.storeGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .isInstanceOf(ConnectionEndedException.class);
        verifyNoInteractions(organizations);
    }

    private static Workspace workspace(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setAccountLogin(GROUP);
        return workspace;
    }

    private static RepositoryToMonitor monitor(long nativeId) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setConnectionId(7L);
        monitor.setNameWithOwner(PROJECT);
        monitor.setNativeId(nativeId);
        return monitor;
    }

    private static Group storedGroup() {
        var group = new Group();
        group.setId(5L);
        group.setProviderId(PROVIDER_ID);
        group.setFullPath(GROUP);
        return group;
    }

    private static Project storedProject(String path) {
        var project = new Project();
        project.setId(701L);
        project.setNativeId(700L);
        project.setProviderId(PROVIDER_ID);
        project.setPathWithNamespace(path);
        return project;
    }
}
