package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WorkspaceActorSelectorTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;
    private static final List<Long> LINK_ORDER = List.of(11L, 22L);

    private final ConnectedProvider provider = mock(ConnectedProvider.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final WorkspaceActorSelector selector = new WorkspaceActorSelector(provider, providers);

    @Test
    void shouldSelectTheFirstLinkedActorWhenTheWorkspaceHasNoActiveScmConnection() {
        when(provider.activeSources(WORKSPACE_ID)).thenReturn(List.of());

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

    @Test
    void shouldRequireOneMatchingActorWhenTwoOriginsAreConnected() {
        when(provider.activeSources(WORKSPACE_ID))
                .thenReturn(List.of(
                        new ConnectedProvider.Provider(3L, IntegrationKind.GITLAB, "https://gitlab.example.org", false),
                        new ConnectedProvider.Provider(
                                4L, IntegrationKind.GITLAB, "https://other.example.org", false)));
        var first = new GitProviderRegistry.ActorProfile(
                11L, 1L, "GITLAB", "https://other.example.org", "123", "first", "First", true);
        var second = new GitProviderRegistry.ActorProfile(
                22L, 2L, "GITLAB", "https://gitlab.example.org", "123", "second", "Second", true);
        when(providers.actors(LINK_ORDER)).thenReturn(Map.of(22L, second));
        assertThat(selector.select(WORKSPACE_ID, LINK_ORDER)).contains(22L);
        when(providers.actors(LINK_ORDER)).thenReturn(Map.of(11L, first, 22L, second));
        assertThat(selector.select(WORKSPACE_ID, LINK_ORDER)).isEmpty();
    }

    private void connectGitLab() {
        when(provider.activeSources(WORKSPACE_ID))
                .thenReturn(List.of(
                        new ConnectedProvider.Provider(3L, IntegrationKind.GITLAB, "https://gitlab.lrz.de", false)));
    }
}
