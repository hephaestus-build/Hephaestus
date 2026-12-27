package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.FirstRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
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
}
