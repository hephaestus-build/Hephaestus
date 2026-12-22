package de.tum.cit.aet.hephaestus.connections.scm.github.connect;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GitHubHeldResourcesTest extends BaseUnitTest {
    private final GitHubHeldResources held = new GitHubHeldResources();

    @Test
    void shouldHoldAnInstallationOfTheEnterpriseServerThatTheConnectionNames() {
        var config = new GitHubAppConfig(1L, 77L, "acme", "https://github.example.test/", Set.of());

        assertThat(held.of("1", config, null))
                .containsExactly(new Resource(
                        IntegrationKind.GITHUB,
                        "https://github.example.test",
                        ResourceType.INSTALLATION,
                        "77",
                        "1",
                        null));
    }
}
