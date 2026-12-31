package de.tum.cit.aet.hephaestus.work.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

class ActivityScopeResolverTest extends BaseUnitTest {

    private static final GitProviderRegistry.ActorProfile GITHUB =
            new GitProviderRegistry.ActorProfile(10L, 1L, "GITHUB", "https://github.com", "7", "pat", "Pat", true);
    private static final GitProviderRegistry.ActorProfile GITLAB =
            new GitProviderRegistry.ActorProfile(11L, 2L, "GITLAB", "https://gitlab.com", "7", "pat", "Pat", true);

    @AfterEach
    void clearReader() {
        CurrentScmIdentityHolder.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRequireOneVerifiedActorOnTheSelectedProvider() {
        var registry = mock(GitProviderRegistry.class);
        var scopes = new ActivityScopeResolver(
                registry, mock(WorkspaceProviderAccounts.class), mock(ActivityScmFacts.class));
        var verified = Set.of(10L, 11L);
        CurrentScmIdentityHolder.set(10L, List.of(GITHUB, GITLAB));
        when(registry.actors(verified)).thenReturn(Map.of(10L, GITHUB, 11L, GITLAB));

        assertThat(scopes.ownActor(2L)).isEqualTo(11L);
        assertThatThrownBy(() -> scopes.ownActor(3L)).isInstanceOf(EntityNotFoundException.class);
    }
}
