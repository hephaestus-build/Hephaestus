package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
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
    private WorkspaceActorSelector actorSelector;

    @Mock
    private WorkspaceRepositoryMonitors monitors;

    @Mock
    private SourceConnections sources;

    @Mock
    private ConnectionLocks locks;

    private GitLabOrganizationLinkService service;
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
                actorSelector,
                monitors,
                sources,
                locks);
        IdentityProvider gitLab = TestEntities.gitProvider(PROVIDER_ID, IdentityProviderType.GITLAB);
        group = new Organization();
        group.setId(5L);
        group.setLogin(GROUP);
        group.setProviderId(Objects.requireNonNull(gitLab.getId()));
        project = new Repository();
        project.setNativeId(700L);
        project.setNameWithOwner(PROJECT);
        project.setProviderId(Objects.requireNonNull(gitLab.getId()));

        Workspace owner = workspace(OWNER);
        owner.setOrganizationId(group.getId());
        Workspace second = workspace(SECOND);
        lenient().when(workspaceLookup.find(OWNER)).thenReturn(Optional.of(owner));
        lenient().when(workspaceLookup.find(SECOND)).thenReturn(Optional.of(second));
        lenient().when(providerAccounts.organizationBound(5L)).thenReturn(true);
        lenient()
                .when(providerAccounts.providerAccount(OWNER))
                .thenReturn(Optional.of(new WorkspaceProviderAccounts.ProviderAccount(GROUP, null)));
        lenient().when(actorSelector.connectedProviderId(OWNER)).thenReturn(Optional.of(PROVIDER_ID));
        lenient().when(actorSelector.connectedProviderId(SECOND)).thenReturn(Optional.of(PROVIDER_ID));
        lenient()
                .when(organizationRepository.findByLoginIgnoreCaseAndProviderId(GROUP, PROVIDER_ID))
                .thenReturn(Optional.of(group));
    }

    @Test
    void shouldLetOnlyTheGroupsOwnerRewriteAProjectBothMonitor() {
        when(organizationRepository.findById(5L)).thenReturn(Optional.of(group));
        when(monitors.monitorsOf(OWNER, 700L)).thenReturn(List.of(monitor(700L)));
        when(monitors.monitorsOf(SECOND, 700L)).thenReturn(List.of(monitor(700L)));

        assertThat(service.mayWriteRepository(OWNER, project)).isTrue();
        assertThat(service.mayWriteRepository(SECOND, project))
                .as("a second workspace on the same group reads it with its own, possibly" + " narrower, credentials")
                .isFalse();
    }

    @Test
    void shouldRefuseARepositoryWithoutAMonitorForItsProviderId() {
        when(monitors.monitorsOf(OWNER, 700L)).thenReturn(List.of());

        assertThat(service.mayWriteRepository(OWNER, project)).isFalse();
    }

    @Test
    void shouldLinkTheGroupOnTheConnectedInstanceWhenAnotherInstanceHasTheSamePath() {
        Organization onOtherInstance = new Organization();
        onOtherInstance.setId(6L);
        onOtherInstance.setLogin(GROUP);
        onOtherInstance.setProviderId(PROVIDER_ID + 1);
        when(actorSelector.connectedProviderId(SECOND)).thenReturn(Optional.of(PROVIDER_ID + 1));
        when(organizationRepository.findByLoginIgnoreCaseAndProviderId(GROUP, PROVIDER_ID + 1))
                .thenReturn(Optional.of(onOtherInstance));
        Workspace second = workspace(SECOND);

        service.link(second);

        assertThat(second.getOrganizationId()).isEqualTo(onOtherInstance.getId());
    }

    @Test
    void shouldLinkNothingWithoutAnActiveConnection() {
        when(actorSelector.connectedProviderId(SECOND)).thenReturn(Optional.empty());
        Workspace second = workspace(SECOND);

        service.link(second);

        assertThat(second.getOrganizationId()).isNull();
        verify(organizationRepository, never()).findByLoginIgnoreCaseAndProviderId(any(), anyLong());
    }

    @Test
    void shouldStoreThePathThatTheConnectedGroupHasNow() {
        when(locks.share(OWNER, FENCING_TOKEN)).thenReturn(true);
        when(sources.findActive(OWNER, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(gitLab(7L, 42L, "https://gitlab.example.com")));

        assertThat(service.storeGroupPath(OWNER, FENCING_TOKEN, "course/renamed"))
                .isTrue();

        // Every writer of the two rows locks the workspace first.
        var order = inOrder(workspaces, locks, organizations);
        order.verify(workspaces).renameAccount(OWNER, "course/renamed");
        order.verify(locks).share(OWNER, FENCING_TOKEN);
        order.verify(organizations).follow(42L, GROUP, "course/renamed", PROVIDER_ID);
    }

    @Test
    void shouldLeaveTheTeamsAtTheEarlierPathWhenAnotherWorkspaceHasItsGroupThere() {
        when(locks.share(OWNER, FENCING_TOKEN)).thenReturn(true);
        when(sources.findActive(OWNER, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(gitLab(7L, 42L, "https://gitlab.example.com")));
        when(workspaceLookup.findByAccountLogin(GROUP)).thenReturn(List.of(workspace(SECOND)));

        service.storeGroupPath(OWNER, FENCING_TOKEN, "course/renamed");

        verify(organizations).follow(42L, "course/renamed", "course/renamed", PROVIDER_ID);
    }

    @Test
    void shouldStoreNothingWhenTheGroupKeptItsPath() {
        assertThat(service.storeGroupPath(OWNER, FENCING_TOKEN, GROUP)).isFalse();

        verifyNoInteractions(workspaces, locks, organizations);
    }

    @Test
    void shouldFailWhenTheConnectionEndedAfterThePathWasRead() {
        when(locks.share(OWNER, FENCING_TOKEN)).thenReturn(false);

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
        monitor.setNameWithOwner(PROJECT);
        monitor.setNativeId(nativeId);
        return monitor;
    }
}
