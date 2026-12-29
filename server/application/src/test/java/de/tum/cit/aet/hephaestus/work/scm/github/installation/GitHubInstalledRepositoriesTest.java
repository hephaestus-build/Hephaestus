package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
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
    void shouldAddNoRepositoryThatTheScopeRefusesByItsId() {
        var refused = new FirstRepository(8L, "acme/renamed", "renamed", true, Instant.EPOCH);
        var added = new FirstRepository(9L, "acme/course", "course", true, Instant.EPOCH);
        when(scopeFilter.isRepositoryAllowed("acme/renamed")).thenReturn(true);
        when(scopeFilter.isRepositoryAllowed("acme/course")).thenReturn(true);
        when(scopeFilter.refusesNew("acme/renamed", 8L)).thenReturn(true);
        List<InstallationRepository> monitored = new ArrayList<>();
        doAnswer(invocation -> {
                    monitored.add(invocation.getArgument(1));
                    return null;
                })
                .when(monitors)
                .ensureRepositoryAndMonitorFromSnapshot(anyLong(), any(), any());

        new GitHubInstalledRepositories(mock(), mock(), mock(), mock(), mock(), monitors, scopeFilter)
                .add(INSTALLATION, List.of(refused, added));

        assertThat(monitored).containsExactly(new InstallationRepository(9L, "acme/course", "course", true));
    }

    @ParameterizedTest
    @CsvSource({"ORGANIZATION, 99", "USER,"})
    void shouldStoreTheProfileWithItsTypeAndAnOrganizationOnlyForAnOrganization(
            InstalledAccount.Type type, @Nullable Long organization) {
        List<String> profileTypes = new ArrayList<>();
        List<Long> stored = new ArrayList<>();
        UserRepository users = mock();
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
