package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;

class GitHubInstalledRepositoriesTest extends BaseUnitTest {

    private static final long INSTALLATION = 5001L;

    @Mock
    private WorkspaceRepositoryMonitorService monitors;

    @Mock
    private WorkspaceScopeFilter scopeFilter;

    @Test
    void shouldLinkOnlyTheInstallationThatReportedTheOrganization() {
        ActiveConnections sources = mock();
        WorkspaceRoots roots = mock();
        OrganizationService organizations = mock();
        var organization = new Organization();
        organization.setId(7L);
        when(organizations.upsertIdentity(99L, "acme", 3L)).thenReturn(organization);
        when(sources.activeSources(42L))
                .thenReturn(List.of(gitHubApp(11L, INSTALLATION + 1)))
                .thenReturn(List.of(gitHubApp(11L, INSTALLATION + 1), gitHubApp(12L, INSTALLATION)));
        var installed =
                new GitHubInstalledRepositories(sources, roots, organizations, mock(), mock(), monitors, scopeFilter);
        var account = new InstalledAccount(3L, 99L, "acme", InstalledAccount.Type.ORGANIZATION, null, null);

        installed.follow(INSTALLATION, account, 42L, false, List.of());
        verify(roots, never()).linkOrganization(anyLong(), anyLong(), anyLong());
        installed.follow(INSTALLATION, account, 42L, false, List.of());
        verify(roots).linkOrganization(42L, 12L, 7L);
    }

    @Test
    void shouldAddNoRepositoryThatTheScopeRefusesByItsId() {
        var refused = new FirstRepository(8L, "acme/renamed", "renamed", true, Instant.EPOCH);
        var added = new FirstRepository(9L, "acme/course", "course", true, Instant.EPOCH);
        when(scopeFilter.isRepositoryAllowed("acme/renamed")).thenReturn(true);
        when(scopeFilter.isRepositoryAllowed("acme/course")).thenReturn(true);
        when(scopeFilter.refusesNew("acme/renamed", 8L)).thenReturn(true);
        List<InstallationRepository> monitored = new ArrayList<>();
        doAnswer(invocation -> {
                    monitored.add(invocation.getArgument(3));
                    return null;
                })
                .when(monitors)
                .ensureRepositoryAndMonitorFromSnapshot(anyLong(), anyLong(), anyLong(), any(), any());

        new GitHubInstalledRepositories(mock(), mock(), mock(), mock(), mock(), monitors, scopeFilter)
                .add(42L, 12L, INSTALLATION, List.of(refused, added));

        assertThat(monitored).containsExactly(new InstallationRepository(9L, "acme/course", "course", true));
    }

    @ParameterizedTest
    @CsvSource({"ORGANIZATION, 99", "USER,"})
    void shouldStoreTheProfileWithItsTypeAndAnOrganizationOnlyForAnOrganization(
            InstalledAccount.Type type, @Nullable Long organization) {
        List<String> profileTypes = new ArrayList<>();
        List<Long> stored = new ArrayList<>();
        ProviderUserRepository users = mock();
        OrganizationService organizations = mock();
        doAnswer(invocation -> {
                    profileTypes.add(invocation.getArgument(6));
                    return null;
                })
                .when(users)
                .upsertUser(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        lenient().when(organizations.upsertIdentity(anyLong(), any(), any())).thenAnswer(invocation -> {
            stored.add(invocation.getArgument(0));
            var organizationRow = new Organization();
            organizationRow.setId(7L);
            return organizationRow;
        });

        new GitHubInstalledRepositories(mock(), mock(), organizations, users, mock(), monitors, scopeFilter)
                .follow(INSTALLATION, new InstalledAccount(3L, 99L, "acme", type, null, null), null, true, List.of());

        assertThat(profileTypes).containsExactly(type.name());
        assertThat(stored).isEqualTo(organization == null ? List.of() : List.of(organization));
    }
}
