package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SourceInstance;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class WorkspaceActorSelectorTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;
    private static final List<Long> LINK_ORDER = List.of(11L, 22L);

    private final WorkspaceSourceConnection connections = mock(WorkspaceSourceConnection.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final WorkspaceActorSelector selector = new WorkspaceActorSelector(connections, providers);

    @Test
    void shouldSelectTheFirstLinkedActorWhenTheWorkspaceHasNoActiveScmConnection() {
        when(connections.activeInstance(WORKSPACE_ID)).thenReturn(Optional.empty());

        assertThat(selector.select(WORKSPACE_ID, LINK_ORDER)).contains(11L);
    }

    @Test
    void shouldSelectTheFirstLinkedActorWhenNoMemberActorIsOnTheConnectedInstance() {
        connectGitLab();

        assertThat(selector.select(WORKSPACE_ID, LINK_ORDER)).contains(11L);
    }

    @Test
    void shouldSelectTheActorOnTheConnectedInstanceWhenItWasLinkedLater() {
        connectGitLab();
        when(providers.actors(LINK_ORDER))
                .thenReturn(Map.of(
                        22L,
                        new GitProviderRegistry.ActorProfile(
                                22L, 2L, "GITLAB", "https://gitlab.lrz.de", "123", "developer", "Developer", true)));

        assertThat(selector.select(WORKSPACE_ID, LINK_ORDER)).contains(22L);
    }

    private void connectGitLab() {
        when(connections.activeInstance(WORKSPACE_ID))
                .thenReturn(Optional.of(new SourceInstance(IntegrationKind.GITLAB, "https://gitlab.lrz.de")));
    }
}
