package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class GitLabHeldResourcesTest extends BaseUnitTest {
    private static final BearerToken TOKEN = new BearerToken("glpat-group", null);

    private final GitLabHeldResources held = new GitLabHeldResources();
    private final GitLabConfig config = new GitLabConfig("https://gitlab.example.test", 9L, null);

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

    private static ProviderResource projectHook(String parent) {
        return new ProviderResource(
                IntegrationKind.GITLAB, "https://gitlab.example.test", ResourceType.PROJECT_HOOK, parent, "5", null);
    }
}
