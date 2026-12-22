package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class GitLabHeldResourcesTest extends BaseUnitTest {
    private static final BearerToken TOKEN = new BearerToken("glpat-group", null);

    private final GitLabHeldResources held = new GitLabHeldResources();
    private final GitLabConfig config = new GitLabConfig("https://gitlab.example.test", 9L, null, Set.of(), null);

    @Test
    void shouldRemoveTheHookOfAProjectWithTheTokenOfItsGroup() {
        assertThat(held.removalCredential(
                        projectHook(GitLabHeldResources.projectParent(9L, 7L)), config, () -> Optional.of(TOKEN)))
                .contains(TOKEN);
    }

    @Test
    void shouldNotReadTheTokenOfAnotherGroup() {
        var reads = new AtomicInteger();

        assertThat(held.removalCredential(projectHook(GitLabHeldResources.projectParent(99L, 7L)), config, () -> {
                    reads.incrementAndGet();
                    return Optional.<CredentialBundle>of(TOKEN);
                }))
                .isEmpty();
        assertThat(reads).hasValue(0);
    }

    private static Resource projectHook(String parent) {
        return new Resource(
                IntegrationKind.GITLAB, "https://gitlab.example.test", ResourceType.PROJECT_HOOK, parent, "5", null);
    }
}
