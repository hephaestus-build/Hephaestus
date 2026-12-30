package de.tum.cit.aet.hephaestus.connections.integrations.github.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitHubHeldResourcesTest extends BaseUnitTest {
    private final GitHubHeldResources held = new GitHubHeldResources();

    @Test
    void shouldHoldAnInstallationOfTheEnterpriseServerThatTheConnectionNames() {
        var config = new GitHubAppConfig(1L, 77L, "https://github.example.test/");

        assertThat(held.of(config, null))
                .containsExactly(new ProviderResource(
                        IntegrationKind.GITHUB,
                        "https://github.example.test",
                        ResourceType.INSTALLATION,
                        "77",
                        "1",
                        null));
    }
}
